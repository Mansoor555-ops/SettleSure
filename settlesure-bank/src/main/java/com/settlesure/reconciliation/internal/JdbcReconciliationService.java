package com.settlesure.reconciliation.internal;

import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.instruction.api.RailOutcomeStatus;
import com.settlesure.instruction.api.SettlementStatus;
import com.settlesure.investigation.api.InvestigationService;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.reconciliation.api.ReconciliationService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class JdbcReconciliationService implements ReconciliationService {

    private final JdbcClient jdbcClient;
    private final PaymentInstructionService paymentService;
    private final LedgerService ledgerService;
    private final InvestigationService investigationService;

    public JdbcReconciliationService(
            JdbcClient jdbcClient,
            PaymentInstructionService paymentService,
            LedgerService ledgerService,
            InvestigationService investigationService) {
        this.jdbcClient = jdbcClient;
        this.paymentService = paymentService;
        this.ledgerService = ledgerService;
        this.investigationService = investigationService;
    }

    @Override
    @Transactional
    public ReconciliationSummary reconcileBatch(UUID batchId) {
        UUID runId = UUID.randomUUID();
        List<Map<String, Object>> records = jdbcClient.sql("""
                SELECT rail_correlation_key, amount_minor, currency, rail_status
                  FROM settlement_records
                 WHERE batch_id = :bid
                """)
                .param("bid", batchId)
                .query()
                .listOfRows();

        // Insert run header first so reconciliation_matches FK is satisfied
        jdbcClient.sql("""
                INSERT INTO reconciliation_runs (run_id, batch_id, matched_count, break_count)
                VALUES (:rid, :bid, 0, 0)
                """)
                .param("rid", runId)
                .param("bid", batchId)
                .update();

        Set<String> seenKeys = new HashSet<>();
        int matched = 0;
        int breaks = 0;

        for (Map<String, Object> rec : records) {
            String key = (String) rec.get("rail_correlation_key");
            long amountMinor = ((Number) rec.get("amount_minor")).longValue();
            String currency = (String) rec.get("currency");

            if (!seenKeys.add(key)) {
                breaks++;
                recordMatch(runId, null, key, "BREAK", "DUPLICATE_SETTLEMENT_RECORD", "Duplicate key in CSV batch");
                paymentService.findByRailCorrelationKey(key).ifPresent(p ->
                        investigationService.openCase(p.paymentId(), "DUPLICATE_SETTLEMENT_RECORD", "Duplicate row in batch " + batchId));
                continue;
            }

            Optional<PaymentInstructionView> paymentOpt = paymentService.findByRailCorrelationKey(key);
            if (paymentOpt.isEmpty()) {
                breaks++;
                recordMatch(runId, null, key, "BREAK", "UNMATCHED_EXTERNAL", "No internal payment instruction found");
                continue;
            }

            PaymentInstructionView payment = paymentOpt.get();
            if (payment.railOutcomeStatus() != RailOutcomeStatus.CONFIRMED_SUCCESS
                    || payment.amountMinor() != amountMinor
                    || !payment.currency().equals(currency)) {
                breaks++;
                recordMatch(runId, payment.paymentId(), key, "BREAK", "LEDGER_MISMATCH",
                        "Outcome/amount mismatch vs internal instruction");
                paymentService.transitionSettlement(payment.paymentId(), payment.version(), SettlementStatus.DISCREPANCY);
                investigationService.openCase(payment.paymentId(), "RECON_LEDGER_MISMATCH",
                        "Settlement report mismatch in batch " + batchId);
                continue;
            }

            // 3rd way: check Nostro statement entry matching key + amount + currency
            Integer nostroCount = jdbcClient.sql("""
                    SELECT COUNT(*)
                      FROM nostro_statements
                     WHERE rail_correlation_key = :key
                       AND amount_minor = :amt
                       AND currency = :cur
                       AND direction = 'CREDIT'
                    """)
                    .param("key", key)
                    .param("amt", amountMinor)
                    .param("cur", currency)
                    .query(Integer.class)
                    .single();

            if (nostroCount == 0) {
                breaks++;
                recordMatch(runId, payment.paymentId(), key, "BREAK", "MISSING_NOSTRO_ENTRY",
                        "Matched rail report, but Nostro statement entry missing");
                paymentService.transitionSettlement(payment.paymentId(), payment.version(), SettlementStatus.DISCREPANCY);
                investigationService.openCase(payment.paymentId(), "MISSING_NOSTRO_ENTRY",
                        "Awaiting Nostro settlement statement for " + key);
                continue;
            }

            // Exact 3-way match -> mark SETTLED & post DR 2030 / CR 1010 idempotently
            matched++;
            recordMatch(runId, payment.paymentId(), key, "EXACT_3_WAY", "MATCHED", "Ledger + Rail CSV + Nostro matched");
            if (payment.settlementStatus() != SettlementStatus.SETTLED) {
                paymentService.transitionSettlement(payment.paymentId(), payment.version(), SettlementStatus.SETTLED);
                ledgerService.postJournal(new PostJournalCommand(
                        "nostro-settle-" + payment.paymentId(),
                        payment.paymentId(),
                        currency,
                        "NOSTRO_SETTLE",
                        "3-way matched Nostro settlement for " + payment.clientReference(),
                        List.of(
                                new JournalLineRequest("2030", "DEFAULT", Direction.DEBIT, amountMinor),
                                new JournalLineRequest("1010", "DEFAULT", Direction.CREDIT, amountMinor)
                        )));
            }
        }

        jdbcClient.sql("""
                UPDATE reconciliation_runs
                   SET matched_count = :m, break_count = :b
                 WHERE run_id = :rid
                """)
                .param("m", matched)
                .param("b", breaks)
                .param("rid", runId)
                .update();

        return new ReconciliationSummary(runId, matched, breaks);
    }

    private void recordMatch(UUID runId, UUID paymentId, String key, String matchType, String reasonCode, String details) {
        jdbcClient.sql("""
                INSERT INTO reconciliation_matches (
                    match_id, run_id, payment_id, rail_correlation_key, match_type, reason_code, details
                )
                VALUES (:mid, :rid, :pid, :key, :mtype, :reason, :details)
                """)
                .param("mid", UUID.randomUUID())
                .param("rid", runId)
                .param("pid", paymentId)
                .param("key", key)
                .param("mtype", matchType)
                .param("reason", reasonCode)
                .param("details", details)
                .update();
    }
}
