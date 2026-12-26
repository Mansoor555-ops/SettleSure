package com.settlesure.simrail;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

@RestController
@RequestMapping("/simrail/v1")
public class SimRailController {

    private final JdbcClient jdbcClient;
    private final AtomicReference<SimRailScenario> defaultScenario = new AtomicReference<>(SimRailScenario.HAPPY_PATH);

    public SimRailController(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public record SimRailPaymentRequest(
            String railCorrelationKey,
            long amountMinor,
            String currency,
            String destinationRef
    ) {
    }

    public record SimRailPaymentResponse(
            String railCorrelationKey,
            String status,
            String externalRef
    ) {
    }

    @GetMapping("/admin/scenario")
    public Map<String, String> getDefaultScenario() {
        return Map.of("scenario", defaultScenario.get().name());
    }

    @PostMapping("/admin/scenario")
    public Map<String, String> setDefaultScenario(@RequestBody Map<String, String> req) {
        SimRailScenario next = SimRailScenario.valueOf(req.get("scenario"));
        defaultScenario.set(next);
        return Map.of("scenario", next.name());
    }

    @PostMapping("/payments")
    public ResponseEntity<SimRailPaymentResponse> submit(
            @RequestHeader(value = "X-SimRail-Scenario", required = false) SimRailScenario headerScenario,
            @RequestHeader(value = "X-SimRail-Seed", defaultValue = "1") long seed,
            @RequestBody SimRailPaymentRequest req) {

        SimRailScenario scenario = headerScenario != null ? headerScenario : defaultScenario.get();

        if (scenario == SimRailScenario.TEMPORARY_OUTAGE) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(new SimRailPaymentResponse(req.railCorrelationKey(), "UNAVAILABLE", "ERR-503"));
        }

        if (scenario == SimRailScenario.REQUEST_LOST) {
            recordTruth(req, scenario, seed, "NEVER_RECEIVED", Instant.now());
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                    .body(new SimRailPaymentResponse(req.railCorrelationKey(), "TIMEOUT", "ERR-504"));
        }

        String truth = switch (scenario) {
            case RECEIVED_NOT_PROCESSED -> "FAILED";
            case HAPPY_PATH, PROCESSED_RESPONSE_LOST, DELAYED_STATUS_VISIBILITY -> "SUCCEEDED";
            default -> "FAILED";
        };

        Instant visibleAfter = (scenario == SimRailScenario.DELAYED_STATUS_VISIBILITY)
                ? Instant.now().plusSeconds(2)
                : Instant.now();

        recordTruth(req, scenario, seed, truth, visibleAfter);

        if (scenario == SimRailScenario.PROCESSED_RESPONSE_LOST) {
            // Payment succeeded in hidden truth, but response is lost (simulated 504)
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT)
                    .body(new SimRailPaymentResponse(req.railCorrelationKey(), "TIMEOUT", "ERR-504"));
        }

        return ResponseEntity.ok(new SimRailPaymentResponse(
                req.railCorrelationKey(), truth, "SR-" + req.railCorrelationKey()));
    }

    @GetMapping("/payments/{railCorrelationKey}")
    public ResponseEntity<Map<String, String>> queryStatus(@PathVariable String railCorrelationKey) {
        Optional<Map<String, Object>> rowOpt = jdbcClient.sql("""
                SELECT hidden_truth_status, visible_after
                  FROM rail_transactions
                 WHERE rail_correlation_key = :key
                """)
                .param("key", railCorrelationKey)
                .query()
                .listOfRows()
                .stream()
                .findFirst();

        if (rowOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("railCorrelationKey", railCorrelationKey, "status", "NOT_FOUND"));
        }

        Map<String, Object> row = rowOpt.get();
        String truth = (String) row.get("hidden_truth_status");
        Instant visibleAfter = ((java.sql.Timestamp) row.get("visible_after")).toInstant();

        if ("NEVER_RECEIVED".equals(truth) || Instant.now().isBefore(visibleAfter)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("railCorrelationKey", railCorrelationKey, "status", "NOT_FOUND"));
        }

        return ResponseEntity.ok(Map.of(
                "railCorrelationKey", railCorrelationKey,
                "status", truth,
                "externalRef", "SR-POLL-" + railCorrelationKey
        ));
    }

    private void recordTruth(
            SimRailPaymentRequest req, SimRailScenario scenario, long seed,
            String truth, Instant visibleAfter) {
        jdbcClient.sql("""
                INSERT INTO rail_transactions (
                    rail_correlation_key, amount_minor, currency, destination_ref,
                    scenario, seed, hidden_truth_status, visible_after
                )
                VALUES (:key, :amount, :currency, :dest, :scenario, :seed, :truth, :visibleAfter)
                ON CONFLICT (rail_correlation_key) DO NOTHING
                """)
                .param("key", req.railCorrelationKey())
                .param("amount", req.amountMinor())
                .param("currency", req.currency())
                .param("dest", req.destinationRef())
                .param("scenario", scenario.name())
                .param("seed", seed)
                .param("truth", truth)
                .param("visibleAfter", java.sql.Timestamp.from(visibleAfter))
                .update();
    }
}
