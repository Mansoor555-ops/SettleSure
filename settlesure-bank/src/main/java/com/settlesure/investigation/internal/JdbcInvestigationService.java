package com.settlesure.investigation.internal;

import com.settlesure.instruction.api.InvestigationStatus;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.investigation.api.InvestigationService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class JdbcInvestigationService implements InvestigationService {

    private final JdbcClient jdbcClient;
    private final PaymentInstructionService paymentService;

    public JdbcInvestigationService(JdbcClient jdbcClient, PaymentInstructionService paymentService) {
        this.jdbcClient = jdbcClient;
        this.paymentService = paymentService;
    }

    @Override
    @Transactional
    public UUID openCase(UUID paymentId, String reasonCode, String notes) {
        UUID caseId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO investigation_cases (case_id, payment_id, reason_code, status, notes)
                VALUES (:cid, :pid, :reason, 'OPEN', :notes)
                """)
                .param("cid", caseId)
                .param("pid", paymentId)
                .param("reason", reasonCode)
                .param("notes", notes)
                .update();

        PaymentInstructionView current = paymentService.getById(paymentId);
        if (current.investigationStatus() == InvestigationStatus.NONE ||
                current.investigationStatus() == InvestigationStatus.CLOSED) {
            paymentService.transitionInvestigation(paymentId, current.version(), InvestigationStatus.OPEN);
        }
        return caseId;
    }

    @Override
    @Transactional
    public void markPendingApproval(UUID caseId) {
        UUID paymentId = getPaymentId(caseId);
        jdbcClient.sql("UPDATE investigation_cases SET status = 'PENDING_APPROVAL', updated_at = NOW() WHERE case_id = :cid")
                .param("cid", caseId)
                .update();
        PaymentInstructionView current = paymentService.getById(paymentId);
        paymentService.transitionInvestigation(paymentId, current.version(), InvestigationStatus.PENDING_APPROVAL);
    }

    @Override
    @Transactional
    public void resolveCase(UUID caseId, String resolutionNotes) {
        UUID paymentId = getPaymentId(caseId);
        jdbcClient.sql("""
                UPDATE investigation_cases
                   SET status = 'RESOLVED',
                       notes = COALESCE(notes, '') || ' | ' || :notes,
                       updated_at = NOW()
                 WHERE case_id = :cid
                """)
                .param("cid", caseId)
                .param("notes", resolutionNotes)
                .update();
        PaymentInstructionView current = paymentService.getById(paymentId);
        paymentService.transitionInvestigation(paymentId, current.version(), InvestigationStatus.RESOLVED);
    }

    private UUID getPaymentId(UUID caseId) {
        return jdbcClient.sql("SELECT payment_id FROM investigation_cases WHERE case_id = :cid")
                .param("cid", caseId)
                .query(UUID.class)
                .single();
    }
}
