package com.settlesure.instruction.api;

import java.util.Optional;
import java.util.UUID;

public interface PaymentInstructionService {

    PaymentInstructionView initiate(InitiatePaymentCommand command);

    PaymentInstructionView getById(UUID paymentId);

    Optional<PaymentInstructionView> findByRailCorrelationKey(String railCorrelationKey);

    PaymentInstructionView cancel(UUID paymentId, String actorId);

    PaymentInstructionView transitionDispatch(UUID paymentId, long expectedVersion, DispatchStatus newStatus);

    PaymentInstructionView transitionRailOutcome(UUID paymentId, long expectedVersion, RailOutcomeStatus newStatus);

    PaymentInstructionView transitionSettlement(UUID paymentId, long expectedVersion, SettlementStatus newStatus);

    PaymentInstructionView transitionReturn(UUID paymentId, long expectedVersion, ReturnStatus newStatus);

    PaymentInstructionView transitionInvestigation(UUID paymentId, long expectedVersion, InvestigationStatus newStatus);
}
