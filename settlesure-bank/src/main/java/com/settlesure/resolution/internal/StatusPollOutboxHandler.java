package com.settlesure.resolution.internal;

import com.settlesure.evidence.api.EvidenceService;
import com.settlesure.instruction.api.PaymentInstructionService;
import com.settlesure.instruction.api.PaymentInstructionView;
import com.settlesure.messaging.api.OutboxEventHandler;
import com.settlesure.messaging.api.OutboxEventMessage;
import com.settlesure.rail.api.RailDispatchResult;
import com.settlesure.rail.api.RailDispatchResult.Classification;
import com.settlesure.rail.api.SimRailClient;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class StatusPollOutboxHandler implements OutboxEventHandler {

    private final PaymentInstructionService paymentService;
    private final SimRailClient simRailClient;
    private final EvidenceService evidenceService;

    public StatusPollOutboxHandler(
            PaymentInstructionService paymentService,
            SimRailClient simRailClient,
            EvidenceService evidenceService) {
        this.paymentService = paymentService;
        this.simRailClient = simRailClient;
        this.evidenceService = evidenceService;
    }

    @Override
    public String supportedEventType() {
        return "STATUS_POLL";
    }

    @Override
    public void handle(OutboxEventMessage message) {
        PaymentInstructionView payment = paymentService.getById(message.aggregateId());
        RailDispatchResult result = simRailClient.queryStatus(payment.railCorrelationKey());

        String claimed = switch (result.classification()) {
            case SUCCEEDED -> "SUCCEEDED";
            case FAILED -> "FAILED";
            case PENDING -> "PENDING";
            case NOT_FOUND -> "NOT_FOUND";
            default -> "UNKNOWN";
        };

        if (result.classification() != Classification.TIMEOUT) {
            evidenceService.recordEvidence(
                    payment.paymentId(),
                    "STATUS_POLL",
                    result.externalRef() != null ? result.externalRef() : UUID.randomUUID().toString(),
                    claimed,
                    result.rawPayloadJson());
        }
    }
}
