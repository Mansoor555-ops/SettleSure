package com.settlesure.ledger.api;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record PostJournalCommand(
        String idempotencyKey,
        UUID paymentId,
        String currency,
        String entryType,
        String description,
        List<JournalLineRequest> lines
) {
    public PostJournalCommand {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(currency, "currency must not be null");
        Objects.requireNonNull(entryType, "entryType must not be null");
        Objects.requireNonNull(description, "description must not be null");
        Objects.requireNonNull(lines, "lines must not be null");
        if (idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        if (lines.size() < 2) {
            throw new IllegalArgumentException("A journal entry requires at least 2 lines");
        }
        lines = List.copyOf(lines);
    }
}
