package com.settlesure.resolution.internal;

import com.settlesure.audit.api.AuditRecordCommand;
import com.settlesure.audit.api.AuditService;
import com.settlesure.evidence.api.EvidenceRecordedEvent;
import com.settlesure.evidence.api.EvidenceService;
import com.settlesure.instruction.api.*;
import com.settlesure.investigation.api.InvestigationService;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import com.settlesure.resolution.api.ResolutionService;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class JdbcResolutionService implements ResolutionService {

    private final JdbcClient jdbcClient;
    private final PaymentInstructionService paymentService;
    private final EvidenceService evidenceService;
    private final LedgerService ledgerService;
    private final InvestigationService investigationService;
    private final AuditService auditService;

    public JdbcResolutionService(
            JdbcClient jdbcClient,
            PaymentInstructionService paymentService,
            EvidenceService evidenceService,
            LedgerService ledgerService,
            InvestigationService investigationService,
            AuditService auditService) {
        this.jdbcClient = jdbcClient;
        this.paymentService = paymentService;
        this.evidenceService = evidenceService;
        this.ledgerService = ledgerService;
        this.investigationService = investigationService;
        this.auditService = auditService;
    }

    @EventListener
    public void onEvidenceRecorded(EvidenceRecordedEvent event) {
        evaluate(event.paymentId());
    }

    @Override
    @Transactional
    public void evaluate(UUID paymentId) {
        PaymentInstructionView payment = paymentService.getById(paymentId);
        List<String> outcomes = evidenceService.getDistinctClaimedOutcomes(paymentId);

        boolean hasSuccess = outcomes.contains("SUCCEEDED");
        boolean hasFailure = outcomes.contains("FAILED");
        boolean hasPending = outcomes.contains("PENDING");

        // Contradiction check: both SUCCEEDED and FAILED observed, or terminal state contradicted
        if ((hasSuccess && hasFailure)
                || (payment.railOutcomeStatus() == RailOutcomeStatus.CONFIRMED_SUCCESS && hasFailure)
                || (payment.railOutcomeStatus() == RailOutcomeStatus.CONFIRMED_FAILURE && hasSuccess)) {
            if (payment.railOutcomeStatus() != RailOutcomeStatus.AMBIGUOUS
                    && payment.railOutcomeStatus() != RailOutcomeStatus.CONFIRMED_SUCCESS
                    && payment.railOutcomeStatus() != RailOutcomeStatus.CONFIRMED_FAILURE) {
                transitionAndLog(payment, RailOutcomeStatus.AMBIGUOUS, "Contradictory evidence: " + outcomes);
            }
            if (payment.investigationStatus() == InvestigationStatus.NONE) {
                investigationService.openCase(paymentId, "CONTRADICTORY_EVIDENCE",
                        "Conflicting outcomes observed: " + outcomes);
            }
            return;
        }

        if (payment.railOutcomeStatus() == RailOutcomeStatus.CONFIRMED_SUCCESS
                || payment.railOutcomeStatus() == RailOutcomeStatus.CONFIRMED_FAILURE
                || payment.railOutcomeStatus() == RailOutcomeStatus.AMBIGUOUS) {
            return;
        }

        if (hasSuccess) {
            transitionAndLog(payment, RailOutcomeStatus.CONFIRMED_SUCCESS, "Consistent SUCCEEDED evidence");
            ledgerService.postJournal(new PostJournalCommand(
                    "confirm-" + paymentId,
                    paymentId,
                    payment.currency(),
                    "CONFIRM_SUCCESS",
                    "Confirm rail success for " + payment.clientReference(),
                    List.of(
                            new JournalLineRequest("2020", "DEFAULT", Direction.DEBIT, payment.amountMinor()),
                            new JournalLineRequest("2030", "DEFAULT", Direction.CREDIT, payment.amountMinor())
                    )));
        } else if (hasFailure) {
            transitionAndLog(payment, RailOutcomeStatus.CONFIRMED_FAILURE, "Consistent FAILED evidence");
            ledgerService.postJournal(new PostJournalCommand(
                    "refund-" + paymentId,
                    paymentId,
                    payment.currency(),
                    "FAILURE_REFUND",
                    "Refund failed payment " + payment.clientReference(),
                    List.of(
                            new JournalLineRequest("2020", "DEFAULT", Direction.DEBIT, payment.amountMinor()),
                            new JournalLineRequest("2010", payment.sourceAccountId(), Direction.CREDIT, payment.amountMinor())
                    )));
        } else if (hasPending && payment.railOutcomeStatus() == RailOutcomeStatus.UNKNOWN) {
            transitionAndLog(payment, RailOutcomeStatus.PENDING_AT_RAIL, "Rail acknowledged async processing");
        }
    }

    private void transitionAndLog(PaymentInstructionView payment, RailOutcomeStatus next, String reason) {
        paymentService.transitionRailOutcome(payment.paymentId(), payment.version(), next);
        jdbcClient.sql("""
                INSERT INTO resolution_decisions (decision_id, payment_id, previous_outcome, new_outcome, reason)
                VALUES (:did, :pid, :prev, :next, :reason)
                """)
                .param("did", UUID.randomUUID())
                .param("pid", payment.paymentId())
                .param("prev", payment.railOutcomeStatus().name())
                .param("next", next.name())
                .param("reason", reason)
                .update();
        auditService.record(new AuditRecordCommand(
                "RESOLUTION_ENGINE", "RAIL_OUTCOME_CHANGED", "PAYMENT_INSTRUCTION",
                payment.paymentId().toString(), payment.railCorrelationKey(),
                payment.railOutcomeStatus().name(), next.name()));
    }
}
