package com.settlesure.instruction.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlesure.audit.api.AuditRecordCommand;
import com.settlesure.audit.api.AuditService;
import com.settlesure.idempotency.api.IdempotencyService;
import com.settlesure.idempotency.api.IdempotentResponse;
import com.settlesure.instruction.api.*;
import com.settlesure.ledger.api.CurrencyConfig;
import com.settlesure.ledger.api.Direction;
import com.settlesure.ledger.api.JournalLineRequest;
import com.settlesure.ledger.api.LedgerService;
import com.settlesure.ledger.api.PostJournalCommand;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class JdbcPaymentInstructionService implements PaymentInstructionService {

    private static final String IDEM_SCOPE = "PAYMENT_INITIATE";

    private final JdbcClient jdbcClient;
    private final IdempotencyService idempotencyService;
    private final LedgerService ledgerService;
    private final AuditService auditService;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    public JdbcPaymentInstructionService(
            JdbcClient jdbcClient,
            IdempotencyService idempotencyService,
            LedgerService ledgerService,
            AuditService auditService,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.idempotencyService = idempotencyService;
        this.ledgerService = ledgerService;
        this.auditService = auditService;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public PaymentInstructionView initiate(InitiatePaymentCommand cmd) {
        CurrencyConfig.of(cmd.currency());

        String canonicalPayload = String.join("|",
                cmd.clientReference(), cmd.sourceAccountId(), cmd.destinationRef(),
                String.valueOf(cmd.amountMinor()), cmd.currency());
        String payloadHash = idempotencyService.sha256(canonicalPayload);

        Optional<IdempotentResponse> existing = idempotencyService.findExisting(
                IDEM_SCOPE, cmd.idempotencyKey(), payloadHash);
        if (existing.isPresent()) {
            return deserialize(existing.get().responseBody());
        }

        UUID paymentId = UUID.randomUUID();
        String railCorrelationKey = "RAIL-" + paymentId;

        jdbcClient.sql("""
                INSERT INTO payment_instructions (
                    payment_id, client_reference, rail_correlation_key,
                    source_account_id, destination_ref, amount_minor, currency,
                    instruction_status, dispatch_status, rail_outcome_status,
                    settlement_status, return_status, investigation_status, version
                )
                VALUES (
                    :paymentId, :clientRef, :railKey,
                    :sourceAcct, :destRef, :amountMinor, :currency,
                    'ACCEPTED', 'NOT_DISPATCHED', 'UNKNOWN',
                    'UNSETTLED', 'NONE', 'NONE', 0
                )
                """)
                .param("paymentId", paymentId)
                .param("clientRef", cmd.clientReference())
                .param("railKey", railCorrelationKey)
                .param("sourceAcct", cmd.sourceAccountId())
                .param("destRef", cmd.destinationRef())
                .param("amountMinor", cmd.amountMinor())
                .param("currency", cmd.currency())
                .update();

        ledgerService.postJournal(new PostJournalCommand(
                "reserve-" + paymentId,
                paymentId,
                cmd.currency(),
                "RESERVE_HOLD",
                "Reserve funds for payment " + cmd.clientReference(),
                List.of(
                        new JournalLineRequest("2010", cmd.sourceAccountId(), Direction.DEBIT, cmd.amountMinor()),
                        new JournalLineRequest("2020", "DEFAULT", Direction.CREDIT, cmd.amountMinor())
                )
        ));

        PaymentInstructionView view = getById(paymentId);
        idempotencyService.record(IDEM_SCOPE, cmd.idempotencyKey(), payloadHash, 202, serialize(view));
        auditService.record(new AuditRecordCommand(
                cmd.actorId(), "PAYMENT_INITIATED", "PAYMENT_INSTRUCTION",
                paymentId.toString(), railCorrelationKey, null, "ACCEPTED"));

        eventPublisher.publishEvent(new PaymentAcceptedEvent(
                paymentId, railCorrelationKey, cmd.amountMinor(), cmd.currency(), cmd.destinationRef()));

        return view;
    }

    @Override
    @Transactional(readOnly = true)
    public PaymentInstructionView getById(UUID paymentId) {
        return jdbcClient.sql("SELECT * FROM payment_instructions WHERE payment_id = :paymentId")
                .param("paymentId", paymentId)
                .query(this::mapRow)
                .optional()
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found: " + paymentId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PaymentInstructionView> findByRailCorrelationKey(String railCorrelationKey) {
        return jdbcClient.sql("SELECT * FROM payment_instructions WHERE rail_correlation_key = :railKey")
                .param("railKey", railCorrelationKey)
                .query(this::mapRow)
                .optional();
    }

    @Override
    @Transactional
    public PaymentInstructionView cancel(UUID paymentId, String actorId) {
        PaymentInstructionView current = getById(paymentId);
        if (current.instructionStatus() != InstructionStatus.ACCEPTED) {
            throw new IllegalStateException("Only ACCEPTED instructions can be cancelled");
        }
        if (current.dispatchStatus() != DispatchStatus.NOT_DISPATCHED) {
            throw new IllegalStateException("Cannot cancel payment after dispatch started: " + current.dispatchStatus());
        }

        int updated = jdbcClient.sql("""
                UPDATE payment_instructions
                   SET instruction_status = 'CANCELLED',
                       version = version + 1,
                       updated_at = NOW()
                 WHERE payment_id = :paymentId
                   AND version = :version
                """)
                .param("paymentId", paymentId)
                .param("version", current.version())
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Concurrent modification on payment " + paymentId);
        }

        ledgerService.postJournal(new PostJournalCommand(
                "cancel-release-" + paymentId,
                paymentId,
                current.currency(),
                "CANCEL_RELEASE",
                "Release hold on cancelled payment " + current.clientReference(),
                List.of(
                        new JournalLineRequest("2020", "DEFAULT", Direction.DEBIT, current.amountMinor()),
                        new JournalLineRequest("2010", current.sourceAccountId(), Direction.CREDIT, current.amountMinor())
                )
        ));

        auditService.record(new AuditRecordCommand(
                actorId, "PAYMENT_CANCELLED", "PAYMENT_INSTRUCTION",
                paymentId.toString(), current.railCorrelationKey(), "ACCEPTED", "CANCELLED"));

        return getById(paymentId);
    }

    @Override
    @Transactional
    public PaymentInstructionView transitionDispatch(UUID paymentId, long expectedVersion, DispatchStatus newStatus) {
        PaymentInstructionView current = getById(paymentId);
        if (current.instructionStatus() != InstructionStatus.ACCEPTED) {
            throw new IllegalStateException("Cannot dispatch non-ACCEPTED instruction");
        }
        return updateDimension(paymentId, expectedVersion, "dispatch_status", newStatus.name());
    }

    @Override
    @Transactional
    public PaymentInstructionView transitionRailOutcome(UUID paymentId, long expectedVersion, RailOutcomeStatus newStatus) {
        PaymentInstructionView current = getById(paymentId);
        if (current.dispatchStatus() == DispatchStatus.NOT_DISPATCHED) {
            throw new IllegalStateException("Cannot transition rail outcome before dispatch");
        }
        return updateDimension(paymentId, expectedVersion, "rail_outcome_status", newStatus.name());
    }

    @Override
    @Transactional
    public PaymentInstructionView transitionSettlement(UUID paymentId, long expectedVersion, SettlementStatus newStatus) {
        PaymentInstructionView current = getById(paymentId);
        if (newStatus == SettlementStatus.SETTLED && current.railOutcomeStatus() != RailOutcomeStatus.CONFIRMED_SUCCESS) {
            throw new IllegalStateException("Cannot mark SETTLED when rail outcome is " + current.railOutcomeStatus());
        }
        return updateDimension(paymentId, expectedVersion, "settlement_status", newStatus.name());
    }

    @Override
    @Transactional
    public PaymentInstructionView transitionReturn(UUID paymentId, long expectedVersion, ReturnStatus newStatus) {
        PaymentInstructionView current = getById(paymentId);
        if (newStatus != ReturnStatus.NONE &&
                (current.railOutcomeStatus() != RailOutcomeStatus.CONFIRMED_SUCCESS
                        || current.settlementStatus() != SettlementStatus.SETTLED)) {
            throw new IllegalStateException("Return requires CONFIRMED_SUCCESS and SETTLED payment");
        }
        return updateDimension(paymentId, expectedVersion, "return_status", newStatus.name());
    }

    @Override
    @Transactional
    public PaymentInstructionView transitionInvestigation(UUID paymentId, long expectedVersion, InvestigationStatus newStatus) {
        return updateDimension(paymentId, expectedVersion, "investigation_status", newStatus.name());
    }

    private PaymentInstructionView updateDimension(UUID paymentId, long expectedVersion, String column, String value) {
        String sql = """
                UPDATE payment_instructions
                   SET %s = :val,
                       version = version + 1,
                       updated_at = NOW()
                 WHERE payment_id = :paymentId
                   AND version = :version
                """.formatted(column);
        int updated = jdbcClient.sql(sql)
                .param("val", value)
                .param("paymentId", paymentId)
                .param("version", expectedVersion)
                .update();
        if (updated == 0) {
            throw new OptimisticLockingFailureException("Optimistic lock conflict on payment " + paymentId);
        }
        return getById(paymentId);
    }

    private PaymentInstructionView mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new PaymentInstructionView(
                rs.getObject("payment_id", UUID.class),
                rs.getString("client_reference"),
                rs.getString("rail_correlation_key"),
                rs.getString("source_account_id"),
                rs.getString("destination_ref"),
                rs.getLong("amount_minor"),
                rs.getString("currency"),
                InstructionStatus.valueOf(rs.getString("instruction_status")),
                DispatchStatus.valueOf(rs.getString("dispatch_status")),
                RailOutcomeStatus.valueOf(rs.getString("rail_outcome_status")),
                SettlementStatus.valueOf(rs.getString("settlement_status")),
                ReturnStatus.valueOf(rs.getString("return_status")),
                InvestigationStatus.valueOf(rs.getString("investigation_status")),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private String serialize(PaymentInstructionView view) {
        try {
            return objectMapper.writeValueAsString(view);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize PaymentInstructionView", e);
        }
    }

    private PaymentInstructionView deserialize(String json) {
        try {
            return objectMapper.readValue(json, PaymentInstructionView.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize PaymentInstructionView", e);
        }
    }
}
