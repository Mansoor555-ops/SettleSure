package com.settlesure.dispatch.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.settlesure.dispatch.api.RailEvidenceObservedEvent;
import com.settlesure.instruction.api.DispatchStatus;
import com.settlesure.instruction.api.PaymentAcceptedEvent;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.messaging.api.OutboxEventHandler;
import com.settlesure.messaging.api.OutboxEventMessage;
import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Component
public class DispatchOutboxHandler implements OutboxEventHandler {

    private final JdbcClient jdbcClient;
    private final PaymentInstructionService paymentService;
    private final SimRailClient simRailClient;
    private final TransactionTemplate txTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;

    public DispatchOutboxHandler(
            JdbcClient jdbcClient,
            PaymentInstructionService paymentService,
            SimRailClient simRailClient,
            TransactionTemplate txTemplate,
            ApplicationEventPublisher eventPublisher,
            ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.paymentService = paymentService;
        this.simRailClient = simRailClient;
        this.txTemplate = txTemplate;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
    }

    @Override
    public String supportedEventType() {
        return "DISPATCH_PAYMENT";
    }

    @Override
    public void handle(OutboxEventMessage message) {
        PaymentAcceptedEvent payload = parse(message.payloadJson());
        UUID attemptId = UUID.randomUUID();

        // TX 1: Persist DISPATCH_PENDING BEFORE any network call
        Boolean shouldSend = txTemplate.execute(status -> {
            PaymentInstructionView current = paymentService.getById(payload.paymentId());
            if (current.dispatchStatus() != DispatchStatus.NOT_DISPATCHED &&
                    current.dispatchStatus() != DispatchStatus.DISPATCH_FAILED_RETRYABLE) {
                return false;
            }
            paymentService.transitionDispatch(current.paymentId(), current.version(), DispatchStatus.DISPATCH_PENDING);
            jdbcClient.sql("""
                    INSERT INTO dispatch_attempts (attempt_id, payment_id, attempt_number, rail_correlation_key, status)
                    VALUES (:aid, :pid,
                            (SELECT COALESCE(MAX(attempt_number), 0) + 1 FROM dispatch_attempts WHERE payment_id = :pid),
                            :railKey, 'DISPATCH_PENDING')
                    """)
                    .param("aid", attemptId)
                    .param("pid", payload.paymentId())
                    .param("railKey", payload.railCorrelationKey())
                    .update();
            return true;
        });

        if (!Boolean.TRUE.equals(shouldSend)) {
            return;
        }

        // Network call strictly OUTSIDE any database transaction
        RailDispatchResult result = simRailClient.sendPayment(
                payload.railCorrelationKey(),
                payload.amountMinor(),
                payload.currency(),
                payload.destinationRef());

        // TX 2: Record outcome & emit evidence
        txTemplate.executeWithoutResult(status -> {
            PaymentInstructionView current = paymentService.getById(payload.paymentId());
            DispatchStatus nextDispatch = switch (result.classification()) {
                case SUCCEEDED, FAILED, PENDING -> DispatchStatus.DISPATCHED;
                case TIMEOUT, NOT_FOUND -> DispatchStatus.DISPATCH_TIMEOUT;
                case RETRYABLE_UNAVAILABLE -> DispatchStatus.DISPATCH_FAILED_RETRYABLE;
            };
            paymentService.transitionDispatch(current.paymentId(), current.version(), nextDispatch);

            jdbcClient.sql("""
                    UPDATE dispatch_attempts
                       SET status = :status,
                           outcome_classification = :outcome,
                           completed_at = NOW()
                     WHERE attempt_id = :aid
                    """)
                    .param("status", nextDispatch.name())
                    .param("outcome", result.classification().name())
                    .param("aid", attemptId)
                    .update();

            if (result.classification() != Classification.RETRYABLE_UNAVAILABLE) {
                String claimed = switch (result.classification()) {
                    case SUCCEEDED -> "SUCCEEDED";
                    case FAILED -> "FAILED";
                    case PENDING -> "PENDING";
                    default -> "UNKNOWN";
                };
                eventPublisher.publishEvent(new RailEvidenceObservedEvent(
                        payload.paymentId(),
                        "SYNC_RESPONSE",
                        result.externalRef() != null ? result.externalRef() : attemptId.toString(),
                        claimed,
                        result.rawPayloadJson()));
            }
        });
    }

    private PaymentAcceptedEvent parse(String json) {
        try {
            return objectMapper.readValue(json, PaymentAcceptedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid DISPATCH_PAYMENT payload", e);
        }
    }
}
