package com.settlesure.evidence.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlesure.evidence.api.EvidenceService;
import com.settlesure.idempotency.api.IdempotencyService;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/webhooks/simrail")
public class SimRailWebhookController {

    private final JdbcClient jdbcClient;
    private final IdempotencyService idempotencyService;
    private final PaymentInstructionService paymentService;
    private final EvidenceService evidenceService;
    private final ObjectMapper objectMapper;
    private final String webhookSecret;

    public SimRailWebhookController(
            JdbcClient jdbcClient,
            IdempotencyService idempotencyService,
            PaymentInstructionService paymentService,
            EvidenceService evidenceService,
            ObjectMapper objectMapper,
            @Value("${settlesure.simrail.webhook-secret:dev-webhook-secret}") String webhookSecret) {
        this.jdbcClient = jdbcClient;
        this.idempotencyService = idempotencyService;
        this.paymentService = paymentService;
        this.evidenceService = evidenceService;
        this.objectMapper = objectMapper;
        this.webhookSecret = webhookSecret;
    }

    @PostMapping
    public ResponseEntity<String> receiveCallback(
            @RequestHeader(value = "X-SimRail-Signature", required = false) String signature,
            @RequestBody String rawBody) throws Exception {

        if (!isValidHmac(rawBody, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid signature");
        }

        JsonNode json = objectMapper.readTree(rawBody);
        String eventId = json.get("eventId").asText();
        String railCorrelationKey = json.get("railCorrelationKey").asText();
        String claimedOutcome = json.get("status").asText();
        String payloadHash = idempotencyService.sha256(rawBody);

        int insertedInbox = jdbcClient.sql("""
                INSERT INTO inbox_events (external_event_id, source, payload_hash)
                VALUES (:eid, 'WEBHOOK_CALLBACK', :hash)
                ON CONFLICT (external_event_id) DO NOTHING
                """)
                .param("eid", eventId)
                .param("hash", payloadHash)
                .update();

        if (insertedInbox == 0) {
            return ResponseEntity.ok("DUPLICATE_IGNORED");
        }

        Optional<PaymentInstructionView> paymentOpt = paymentService.findByRailCorrelationKey(railCorrelationKey);
        if (paymentOpt.isEmpty()) {
            return ResponseEntity.accepted().body("UNKNOWN_CORRELATION_KEY");
        }

        evidenceService.recordEvidence(
                paymentOpt.get().paymentId(),
                "WEBHOOK_CALLBACK",
                eventId,
                claimedOutcome,
                rawBody);

        return ResponseEntity.ok("PROCESSED");
    }

    private boolean isValidHmac(String payload, String providedHex) {
        if (providedHex == null || providedHex.isBlank()) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expectedHex = HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(
                    expectedHex.getBytes(StandardCharsets.UTF_8),
                    providedHex.toLowerCase().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }
}
