package com.settlesure.monitoring.internal;

import com.settlesure.approval.api.ApprovalService;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.instruction.api.ReturnStatus;
import com.settlesure.investigation.api.InvestigationService;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.messaging.api.OutboxService;
import com.settlesure.reconciliation.api.ReconciliationService;
import com.settlesure.reconciliation.api.ReconciliationService.ReconciliationSummary;
import com.settlesure.settlement.api.SettlementService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ui")
public class UiDashboardController {

    private final JdbcClient jdbcClient;
    private final LedgerService ledgerService;
    private final OutboxService outboxService;
    private final SettlementService settlementService;
    private final ReconciliationService reconciliationService;
    private final InvestigationService investigationService;
    private final ApprovalService approvalService;
    private final PaymentInstructionService paymentService;
    private final RestClient simRailAdminClient;

    public UiDashboardController(
            JdbcClient jdbcClient,
            LedgerService ledgerService,
            OutboxService outboxService,
            SettlementService settlementService,
            ReconciliationService reconciliationService,
            InvestigationService investigationService,
            ApprovalService approvalService,
            PaymentInstructionService paymentService,
            @Value("${settlesure.simrail.base-url:http://localhost:8081}") String simRailBaseUrl) {
        this.jdbcClient = jdbcClient;
        this.ledgerService = ledgerService;
        this.outboxService = outboxService;
        this.settlementService = settlementService;
        this.reconciliationService = reconciliationService;
        this.investigationService = investigationService;
        this.approvalService = approvalService;
        this.paymentService = paymentService;
        this.simRailAdminClient = RestClient.builder().baseUrl(simRailBaseUrl).build();
    }

    @PostMapping("/seed")
    public Map<String, Object> seedCustomer(@RequestBody Map<String, Object> req) {
        String accountId = (String) req.getOrDefault("accountId", "CUST-101");
        long amountMinor = ((Number) req.getOrDefault("amountMinor", 100_000)).longValue();
        UUID jid = ledgerService.postJournal(new PostJournalCommand(
                "ui-seed-" + UUID.randomUUID(),
                null,
                "INR",
                "FUNDING",
                "Deposit credit for " + accountId,
                List.of(
                        new JournalLineRequest("1010", "DEFAULT", Direction.DEBIT, amountMinor),
                        new JournalLineRequest("2010", accountId, Direction.CREDIT, amountMinor)
                )));
        return Map.of(
                "journalId", jid,
                "accountId", accountId,
                "newBalanceMinor", ledgerService.getBalanceMinor("2010", accountId, "INR")
        );
    }

    @GetMapping("/payments")
    public List<Map<String, Object>> listPayments() {
        return jdbcClient.sql("""
                SELECT payment_id, client_reference, rail_correlation_key, source_account_id,
                       destination_ref, amount_minor, currency,
                       instruction_status, dispatch_status, rail_outcome_status,
                       settlement_status, return_status, investigation_status, created_at
                  FROM payment_instructions
                 ORDER BY created_at DESC
                 LIMIT 50
                """).query().listOfRows();
    }

    @PostMapping("/outbox/process")
    public Map<String, Object> processOutbox() {
        int processed = outboxService.pollAndProcessBatch(20);
        return Map.of("processed", processed);
    }

    @PostMapping("/payments/{paymentId}/poll")
    public Map<String, Object> triggerStatusPoll(@PathVariable UUID paymentId) {
        paymentService.getById(paymentId);
        outboxService.enqueue("STATUS_POLL", paymentId, "{}");
        int processed = outboxService.pollAndProcessBatch(5);
        PaymentInstructionView updated = paymentService.getById(paymentId);
        return Map.of("processed", processed, "payment", updated);
    }

    @GetMapping("/ledger")
    public Map<String, Object> ledgerSnapshot() {
        List<Map<String, Object>> balances = jdbcClient.sql("""
                SELECT ab.account_code, la.account_name, la.account_type,
                       ab.sub_account_id, ab.currency, ab.balance_minor
                  FROM account_balances ab
                  JOIN ledger_accounts la ON la.account_code = ab.account_code
                 ORDER BY ab.account_code, ab.sub_account_id
                """).query().listOfRows();

        List<Map<String, Object>> journals = jdbcClient.sql("""
                SELECT je.journal_id, je.entry_type, je.description, je.currency, je.posted_at,
                       jl.account_code, jl.sub_account_id, jl.direction, jl.amount_minor
                  FROM journal_entries je
                  JOIN journal_lines jl ON jl.journal_id = je.journal_id
                 ORDER BY je.posted_at DESC, jl.direction DESC
                 LIMIT 60
                """).query().listOfRows();

        return Map.of(
                "balances", balances,
                "journals", journals,
                "trialBalanceDiffMinor", ledgerService.computeTrialBalanceDiffMinor("INR")
        );
    }

    @PostMapping("/reconcile")
    public ReconciliationSummary reconcileCsv(@RequestBody Map<String, String> req) {
        String nostroCsv = req.getOrDefault("nostroCsv", "");
        String railCsv = req.getOrDefault("railCsv", "");
        if (!nostroCsv.isBlank()) {
            settlementService.importNostroCsv(nostroCsv);
        }
        UUID batchId = settlementService.importRailReportCsv(railCsv, null);
        return reconciliationService.reconcileBatch(batchId);
    }

    @GetMapping("/investigations")
    public List<Map<String, Object>> listInvestigations() {
        return jdbcClient.sql("""
                SELECT ic.case_id, ic.payment_id, ic.reason_code, ic.status AS case_status, ic.notes,
                       ar.approval_id, ar.action_type, ar.maker_id, ar.checker_id, ar.status AS approval_status
                  FROM investigation_cases ic
                  LEFT JOIN approval_requests ar ON ar.case_id = ic.case_id
                 ORDER BY ic.created_at DESC
                 LIMIT 50
                """).query().listOfRows();
    }

    @PostMapping("/investigations/open")
    public Map<String, Object> openInvestigation(@RequestBody Map<String, String> req) {
        UUID paymentId = UUID.fromString(req.get("paymentId"));
        UUID caseId = investigationService.openCase(
                paymentId,
                req.getOrDefault("reasonCode", "MANUAL_REVIEW"),
                req.getOrDefault("notes", "Opened from dashboard"));
        return Map.of("caseId", caseId);
    }

    @PostMapping("/approvals/propose")
    public Map<String, Object> proposeApproval(@RequestBody Map<String, String> req, Authentication auth) {
        UUID caseId = UUID.fromString(req.get("caseId"));
        String makerId = auth != null ? auth.getName() : req.get("makerId");
        UUID approvalId = approvalService.propose(
                caseId,
                req.getOrDefault("actionType", "FORCE_REFUND"),
                makerId,
                req.getOrDefault("justification", "Manual resolution"));
        return Map.of("approvalId", approvalId);
    }

    @GetMapping("/payments/{paymentId}/details")
    public Map<String, Object> paymentDetails(@PathVariable UUID paymentId) {
        PaymentInstructionView payment = paymentService.getById(paymentId);
        List<Map<String, Object>> journals = jdbcClient.sql("""
                SELECT je.entry_type, je.posted_at, jl.account_code, jl.sub_account_id, jl.direction, jl.amount_minor
                  FROM journal_entries je
                  JOIN journal_lines jl ON jl.journal_id = je.journal_id
                 WHERE je.payment_id = :pid
                 ORDER BY je.posted_at ASC, jl.direction DESC
                """).param("pid", paymentId).query().listOfRows();
        List<Map<String, Object>> evidence = jdbcClient.sql("""
                SELECT source, external_ref, claimed_outcome, observed_at
                  FROM payment_evidence
                 WHERE payment_id = :pid
                 ORDER BY observed_at ASC
                """).param("pid", paymentId).query().listOfRows();
        List<Map<String, Object>> attempts = jdbcClient.sql("""
                SELECT attempt_number, status, outcome_classification, dispatched_at, completed_at
                  FROM dispatch_attempts
                 WHERE payment_id = :pid
                 ORDER BY attempt_number ASC
                """).param("pid", paymentId).query().listOfRows();

        return Map.of(
                "payment", payment,
                "journals", journals,
                "evidence", evidence,
                "attempts", attempts
        );
    }

    @GetMapping("/simrail/scenario")
    public Map<String, Object> getSimRailScenario() {
        try {
            Map<?, ?> res = simRailAdminClient.get()
                    .uri("/simrail/v1/admin/scenario")
                    .retrieve()
                    .body(Map.class);
            return Map.of("online", true, "scenario", res != null ? res.get("scenario") : "HAPPY_PATH");
        } catch (Exception ex) {
            return Map.of("online", false, "scenario", "OFFLINE");
        }
    }

    @PostMapping("/simrail/scenario")
    public ResponseEntity<Map<String, Object>> setSimRailScenario(@RequestBody Map<String, String> req) {
        try {
            Map<?, ?> res = simRailAdminClient.post()
                    .uri("/simrail/v1/admin/scenario")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(req)
                    .retrieve()
                    .body(Map.class);
            return ResponseEntity.ok(Map.of("online", true, "scenario", res != null ? res.get("scenario") : req.get("scenario")));
        } catch (Exception ex) {
            return ResponseEntity.status(503).body(Map.of("online", false, "error", "SimRail (port 8081) is offline"));
        }
    }

    @PostMapping("/payments/{paymentId}/return")
    public PaymentInstructionView recordReturn(@PathVariable UUID paymentId) {
        PaymentInstructionView p = paymentService.getById(paymentId);
        PaymentInstructionView updated = paymentService.transitionReturn(paymentId, p.version(), ReturnStatus.RETURN_RECEIVED);
        ledgerService.postJournal(new PostJournalCommand(
                "return-rcvd-" + paymentId,
                paymentId,
                p.currency(),
                "RETURN_RECEIVED",
                "Post-settlement return credited to customer " + p.clientReference(),
                List.of(
                        new JournalLineRequest("1020", "DEFAULT", Direction.DEBIT, p.amountMinor()),
                        new JournalLineRequest("2010", p.sourceAccountId(), Direction.CREDIT, p.amountMinor())
                )));
        return updated;
    }

    @PostMapping("/payments/{paymentId}/return-settle")
    public PaymentInstructionView settleReturn(@PathVariable UUID paymentId) {
        PaymentInstructionView p = paymentService.getById(paymentId);
        PaymentInstructionView updated = paymentService.transitionReturn(paymentId, p.version(), ReturnStatus.RETURN_SETTLED);
        ledgerService.postJournal(new PostJournalCommand(
                "return-settle-" + paymentId,
                paymentId,
                p.currency(),
                "RETURN_SETTLED",
                "Nostro credit matched for return " + p.clientReference(),
                List.of(
                        new JournalLineRequest("1010", "DEFAULT", Direction.DEBIT, p.amountMinor()),
                        new JournalLineRequest("1020", "DEFAULT", Direction.CREDIT, p.amountMinor())
                )));
        return updated;
    }

    @PostMapping("/approvals/{approvalId}/decide")
    public ResponseEntity<?> decideApproval(
            @PathVariable UUID approvalId,
            @RequestBody Map<String, Object> req,
            Authentication auth) {
        try {
            String checkerId = auth != null ? auth.getName() : (String) req.get("checkerId");
            boolean approved = Boolean.TRUE.equals(req.get("approved"));
            approvalService.decide(approvalId, checkerId, approved);
            return ResponseEntity.ok(Map.of("status", approved ? "APPROVED" : "REJECTED"));
        } catch (IllegalArgumentException | IllegalStateException ex) {
            return ResponseEntity.unprocessableEntity().body(Map.of("error", ex.getMessage()));
        }
    }
}
