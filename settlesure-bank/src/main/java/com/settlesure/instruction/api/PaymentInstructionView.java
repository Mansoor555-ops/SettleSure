package com.settlesure.instruction.api;

import java.time.Instant;
import java.util.UUID;

public record PaymentInstructionView(
        UUID paymentId,
        String clientReference,
        String railCorrelationKey,
        String sourceAccountId,
        String destinationRef,
        long amountMinor,
        String currency,
        InstructionStatus instructionStatus,
        DispatchStatus dispatchStatus,
        RailOutcomeStatus railOutcomeStatus,
        SettlementStatus settlementStatus,
        ReturnStatus returnStatus,
        InvestigationStatus investigationStatus,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
}
