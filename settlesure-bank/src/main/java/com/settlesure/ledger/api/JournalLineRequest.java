package com.settlesure.ledger.api;

import java.util.Objects;

public record JournalLineRequest(
        String accountCode,
        String subAccountId,
        Direction direction,
        long amountMinor
) {
    public JournalLineRequest {
        Objects.requireNonNull(accountCode, "accountCode must not be null");
        Objects.requireNonNull(subAccountId, "subAccountId must not be null");
        Objects.requireNonNull(direction, "direction must not be null");
        if (accountCode.isBlank()) {
            throw new IllegalArgumentException("accountCode must not be blank");
        }
        if (subAccountId.isBlank()) {
            throw new IllegalArgumentException("subAccountId must not be blank");
        }
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("amountMinor must be strictly positive: " + amountMinor);
        }
    }
}
