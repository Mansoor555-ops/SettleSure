package com.settlesure.instruction.api;

import java.util.UUID;

public record PaymentAcceptedEvent(
        UUID paymentId,
        String railCorrelationKey,
        long amountMinor,
        String currency,
        String destinationRef
) {
}
