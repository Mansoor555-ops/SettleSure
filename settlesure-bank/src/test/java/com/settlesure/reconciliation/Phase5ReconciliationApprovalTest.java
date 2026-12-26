package com.settlesure.reconciliation;

import com.settlesure.approval.api.ApprovalService;
import com.settlesure.instruction.api.*;
import com.settlesure.investigation.api.InvestigationService;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.messaging.api.OutboxService;
import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import com.settlesure.reconciliation.api.ReconciliationService;
import com.settlesure.reconciliation.api.ReconciliationService.ReconciliationSummary;
import com.settlesure.settlement.api.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class Phase5ReconciliationApprovalTest {

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private PaymentInstructionService paymentService;

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private SettlementService settlementService;

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private InvestigationService investigationService;

    @Autowired
    private ApprovalService approvalService;

    @Autowired
    private JdbcClient jdbcClient;

    @MockitoBean
    private SimRailClient simRailClient;

    @Test
    void threeWayReconciliationSettlesExactMatchAndFlagsDuplicates() {
        String cust = "CUST-P5-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Seed",
                List.of(
                        new JournalLineRequest("1010", "DEFAULT", Direction.DEBIT, 50_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 50_000)
                )));

        when(simRailClient.sendPayment(anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(new RailDispatchResult(Classification.SUCCEEDED, "SR-P5-" + UUID.randomUUID(), "{\"status\":\"SUCCEEDED\"}"));

        PaymentInstructionView p = paymentService.initiate(new InitiatePaymentCommand(
                "idem-p5-" + UUID.randomUUID(),
                "REF-P5-" + UUID.randomUUID(),
                cust,
                "BENEF-P5",
                20_000,
                "INR",
                "TEST_USER"));

        outboxService.pollAndProcessBatch(10);
        assertThat(paymentService.getById(p.paymentId()).railOutcomeStatus())
                .isEqualTo(RailOutcomeStatus.CONFIRMED_SUCCESS);

        String railCsv = """
                rail_correlation_key,amount_minor,currency,rail_status
                %s,20000,INR,SUCCEEDED
                %s,20000,INR,SUCCEEDED
                """.formatted(p.railCorrelationKey(), p.railCorrelationKey());

        String nostroCsv = """
                statement_ref,rail_correlation_key,amount_minor,currency,direction,batch_ref
                STMT-%s,%s,20000,INR,CREDIT,BATCH-1
                """.formatted(p.paymentId(), p.railCorrelationKey());

        settlementService.importNostroCsv(nostroCsv);
        UUID batchId = settlementService.importRailReportCsv(railCsv, null);

        ReconciliationSummary summary = reconciliationService.reconcileBatch(batchId);
        assertThat(summary.matchedCount()).isEqualTo(1);
        assertThat(summary.breakCount()).isEqualTo(1);
        assertThat(paymentService.getById(p.paymentId()).settlementStatus()).isEqualTo(SettlementStatus.SETTLED);
        assertThat(ledgerService.computeTrialBalanceDiffMinor("INR")).isZero();
    }

    @Test
    void malformedCsvFailsCleanlyWithoutPartialRecords() {
        UUID batchId = settlementService.importRailReportCsv("bad_header\nrow1,not_a_number,INR,SUCCEEDED", null);
        String status = jdbcClient.sql("SELECT status FROM settlement_batches WHERE batch_id = :bid")
                .param("bid", batchId)
                .query(String.class)
                .single();
        assertThat(status).isEqualTo("PARSE_FAILED");
    }

    @Test
    void makerCheckerEnforcesDualControlAndExecutesApprovedRefund() {
        String cust = "CUST-MC-" + UUID.randomUUID();
        ledgerService.postJournal(new PostJournalCommand(
                "seed-" + cust, null, "INR", "FUNDING", "Seed",
                List.of(
                        new JournalLineRequest("1010", "DEFAULT", Direction.DEBIT, 30_000),
                        new JournalLineRequest("2010", cust, Direction.CREDIT, 30_000)
                )));

        when(simRailClient.sendPayment(anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(new RailDispatchResult(Classification.TIMEOUT, null, "{\"error\":\"timeout\"}"));

        PaymentInstructionView p = paymentService.initiate(new InitiatePaymentCommand(
                "idem-mc-" + UUID.randomUUID(),
                "REF-MC-" + UUID.randomUUID(),
                cust,
                "BENEF-MC",
                10_000,
                "INR",
                "OP_1"));
        outboxService.pollAndProcessBatch(10);

        UUID caseId = investigationService.openCase(p.paymentId(), "TIMEOUT_SLA_EXPIRED", "Confirmed via phone");
        UUID approvalId = approvalService.propose(caseId, "FORCE_REFUND", "maker_alice", "Rail confirmed never received");

        // Same user cannot approve own request
        assertThatThrownBy(() -> approvalService.decide(approvalId, "maker_alice", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Dual control");

        // Different checker approves -> refund executed
        approvalService.decide(approvalId, "checker_bob", true);

        assertThat(ledgerService.getBalanceMinor("2010", cust, "INR")).isEqualTo(30_000);
        assertThat(paymentService.getById(p.paymentId()).railOutcomeStatus()).isEqualTo(RailOutcomeStatus.CONFIRMED_FAILURE);
        assertThat(ledgerService.computeTrialBalanceDiffMinor("INR")).isZero();
    }
}
