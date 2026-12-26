package com.settlesure.monitoring.internal;

import com.settlesure.ledger.api.LedgerService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/monitoring")
public class MonitoringController {

    private final JdbcClient jdbcClient;
    private final LedgerService ledgerService;

    public MonitoringController(JdbcClient jdbcClient, LedgerService ledgerService) {
        this.jdbcClient = jdbcClient;
        this.ledgerService = ledgerService;
    }

    @GetMapping("/summary")
    public Map<String, Object> summary() {
        Integer unresolvedPayments = jdbcClient.sql("""
                SELECT COUNT(*) FROM payment_instructions
                 WHERE rail_outcome_status IN ('UNKNOWN', 'PENDING_AT_RAIL', 'AMBIGUOUS')
                """).query(Integer.class).single();

        Integer openInvestigations = jdbcClient.sql("""
                SELECT COUNT(*) FROM investigation_cases
                 WHERE status IN ('OPEN', 'AWAITING_EVIDENCE', 'PENDING_APPROVAL')
                """).query(Integer.class).single();

        Integer pendingOutbox = jdbcClient.sql("""
                SELECT COUNT(*) FROM outbox_events WHERE status IN ('PENDING', 'PROCESSING')
                """).query(Integer.class).single();

        long trialDiff = ledgerService.computeTrialBalanceDiffMinor("INR");

        return Map.of(
                "unresolvedPayments", unresolvedPayments,
                "openInvestigations", openInvestigations,
                "pendingOutboxEvents", pendingOutbox,
                "trialBalanceDiffInrPaise", trialDiff
        );
    }
}
