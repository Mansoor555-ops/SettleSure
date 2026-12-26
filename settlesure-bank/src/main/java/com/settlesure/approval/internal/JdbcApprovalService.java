package com.settlesure.approval.internal;

import com.settlesure.approval.api.ApprovalService;
import com.settlesure.audit.api.AuditRecordCommand;
import com.settlesure.audit.api.AuditService;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.instruction.api.RailOutcomeStatus;
import com.settlesure.investigation.api.InvestigationService;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class JdbcApprovalService implements ApprovalService {

    private final JdbcClient jdbcClient;
    private final InvestigationService investigationService;
    private final PaymentInstructionService paymentService;
    private final LedgerService ledgerService;
    private final AuditService auditService;

    public JdbcApprovalService(
            JdbcClient jdbcClient,
            InvestigationService investigationService,
            PaymentInstructionService paymentService,
            LedgerService ledgerService,
            AuditService auditService) {
        this.jdbcClient = jdbcClient;
        this.investigationService = investigationService;
        this.paymentService = paymentService;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public UUID propose(UUID caseId, String actionType, String makerId, String justification) {
        UUID approvalId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO approval_requests (approval_id, case_id, action_type, maker_id, status, justification)
                VALUES (:aid, :cid, :atype, :maker, 'PENDING', :just)
                """)
                .param("aid", approvalId)
                .param("cid", caseId)
                .param("atype", actionType)
                .param("maker", makerId)
                .param("just", justification)
                .update();

        investigationService.markPendingApproval(caseId);
        auditService.record(new AuditRecordCommand(
                makerId, "APPROVAL_PROPOSED", "APPROVAL_REQUEST",
                approvalId.toString(), caseId.toString(), null, actionType));
        return approvalId;
    }

    @Override
    @Transactional
    public void decide(UUID approvalId, String checkerId, boolean approved) {
        Map<String, Object> row = jdbcClient.sql("""
                SELECT case_id, action_type, maker_id, status
                  FROM approval_requests
                 WHERE approval_id = :aid
                   FOR UPDATE
                """)
                .param("aid", approvalId)
                .query()
                .singleRow();

        String makerId = (String) row.get("maker_id");
        String status = (String) row.get("status");
        UUID caseId = (UUID) row.get("case_id");
        String actionType = (String) row.get("action_type");

        if (!"PENDING".equals(status)) {
            throw new IllegalStateException("Approval request already decided: " + status);
        }
        if (makerId.equals(checkerId)) {
            throw new IllegalArgumentException("Dual control violation: maker and checker must be different users");
        }

        String nextStatus = approved ? "APPROVED" : "REJECTED";
        jdbcClient.sql("""
                UPDATE approval_requests
                   SET checker_id = :checker,
                       status = :st,
                       decided_at = NOW()
                 WHERE approval_id = :aid
                """)
                .param("checker", checkerId)
                .param("st", nextStatus)
                .param("aid", approvalId)
                .update();

        if (approved && "FORCE_REFUND".equals(actionType)) {
            UUID paymentId = jdbcClient.sql("SELECT payment_id FROM investigation_cases WHERE case_id = :cid")
                    .param("cid", caseId)
                    .query(UUID.class)
                    .single();
            PaymentInstructionView payment = paymentService.getById(paymentId);
            paymentService.transitionRailOutcome(paymentId, payment.version(), RailOutcomeStatus.CONFIRMED_FAILURE);
            ledgerService.postJournal(new PostJournalCommand(
                    "manual-refund-" + approvalId,
                    paymentId,
                    payment.currency(),
                    "MAKER_CHECKER_REFUND",
                    "Dual-control approved refund for " + payment.clientReference(),
                    List.of(
                            new JournalLineRequest("2020", "DEFAULT", Direction.DEBIT, payment.amountMinor()),
                            new JournalLineRequest("2010", payment.sourceAccountId(), Direction.CREDIT, payment.amountMinor())
                    )));
            investigationService.resolveCase(caseId, "Approved FORCE_REFUND by " + checkerId);
        }

        auditService.record(new AuditRecordCommand(
                checkerId, "APPROVAL_" + nextStatus, "APPROVAL_REQUEST",
                approvalId.toString(), caseId.toString(), "PENDING", nextStatus));
    }
}
