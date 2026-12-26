package com.settlesure.instruction.api;

import java.util.Objects;

public record InitiatePaymentCommand(
        String idempotencyKey,
        String clientReference,
        String sourceAccountId,
        String destinationRef,
        long amountMinor,
        String currency,
        String actorId
) {
    public InitiatePaymentCommand {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(clientReference, "clientReference must not be null");
        Objects.requireNonNull(sourceAccountId, "sourceAccountId must not be null");
        Objects.requireNonNull(destinationRef, "destinationRef must not be null");
        Objects.requireNonNull(currency, "currency must not be null");
        Objects.requireNonNull(actorId, "actorId must not be null");
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be strictly positive");
        }
    }
}
