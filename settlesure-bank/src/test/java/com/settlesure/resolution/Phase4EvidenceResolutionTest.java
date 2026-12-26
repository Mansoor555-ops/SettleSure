package com.settlesure.resolution;

import com.settlesure.instruction.api.*;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.messaging.api.OutboxService;
import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase4EvidenceResolutionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private PaymentInstructionService paymentService;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private JdbcClient jdbcClient;

    @MockitoBean
    private SimRailClient simRailClient;

    @Test
    void verifiesHmacDeduplicatesWebhooksAndEscalatesContradictions() throws Exception {
        String cust = "CUST-P4-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Seed",
                List.of(
                        new JournalLineRequest("1010", "NOSTRO-P4", Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 50_000)
                )));

        when(simRailClient.sendPayment(anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(new RailDispatchResult(Classification.PENDING, "SR-PENDING-" + UUID.randomUUID(), "{\"status\":\"PENDING\"}"));

        PaymentInstructionView created = paymentService.initiate(new InitiatePaymentCommand(
                "idem-p4-" + UUID.randomUUID(),
                "REF-P4-" + UUID.randomUUID(),
                cust,
                "BENEF-P4",
                10_000,
                "INR",
                "TEST_USER"));

        outboxService.pollAndProcessBatch(10);
        assertThat(paymentService.getById(created.paymentId()).railOutcomeStatus())
                .isEqualTo(RailOutcomeStatus.PENDING_AT_RAIL);

        String successPayload = """
                {"eventId":"EVT-%s-1","railCorrelationKey":"%s","status":"SUCCEEDED"}
                """.formatted(created.paymentId(), created.railCorrelationKey()).trim();

        // Bad HMAC -> 401
        mockMvc.perform(post("/api/v1/webhooks/simrail")
                        .header("X-SimRail-Signature", "deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(successPayload))
                .andExpect(status().isUnauthorized());

        // Valid HMAC -> 200 PROCESSED -> CONFIRMED_SUCCESS
        mockMvc.perform(post("/api/v1/webhooks/simrail")
                        .header("X-SimRail-Signature", hmac(successPayload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(successPayload))
                .andExpect(status().isOk())
                .andExpect(content().string("PROCESSED"));

        assertThat(paymentService.getById(created.paymentId()).railOutcomeStatus())
                .isEqualTo(RailOutcomeStatus.CONFIRMED_SUCCESS);

        // Duplicate webhook -> 200 DUPLICATE_IGNORED
        mockMvc.perform(post("/api/v1/webhooks/simrail")
                        .header("X-SimRail-Signature", hmac(successPayload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(successPayload))
                .andExpect(status().isOk())
                .andExpect(content().string("DUPLICATE_IGNORED"));

        // Contradictory FAILED webhook -> MUST NOT refund, MUST open InvestigationCase
        String failPayload = """
                {"eventId":"EVT-%s-2","railCorrelationKey":"%s","status":"FAILED"}
                """.formatted(created.paymentId(), created.railCorrelationKey()).trim();

        mockMvc.perform(post("/api/v1/webhooks/simrail")
                        .header("X-SimRail-Signature", hmac(failPayload))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(failPayload))
                .andExpect(status().isOk());

        PaymentInstructionView afterConflict = paymentService.getById(created.paymentId());
        assertThat(afterConflict.investigationStatus()).isEqualTo(InvestigationStatus.OPEN);
        // Customer was NOT refunded automatically!
        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(40_000);

        Integer cases = jdbcClient.sql("SELECT COUNT(*) FROM investigation_cases WHERE payment_id = :pid")
                .param("pid", created.paymentId())
                .query(Integer.class)
                .single();
        assertThat(cases).isEqualTo(1);
    }

    private String hmac(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("dev-webhook-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}
