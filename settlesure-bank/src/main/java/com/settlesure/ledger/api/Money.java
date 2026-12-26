package com.settlesure.ledger.api;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Immutable monetary value represented in exact integer minor units
 * (e.g., paise for INR), paired with its CurrencyUnit.
 */
public record Money(long amountMinor, CurrencyUnit currency) {

    public Money {
        Objects.requireNonNull(currency, "Currency must not be null");
    }

    public static Money ofMinor(long amountMinor, String currencyCode) {
        return new Money(amountMinor, CurrencyConfig.of(currencyCode));
    }

    public static Money inrPaise(long paise) {
        return new Money(paise, CurrencyConfig.INR);
    }

    public Money requirePositive() {
        if (amountMinor <= 0) {
            throw new IllegalArgumentException("Amount must be strictly positive, got: " + amountMinor);
        }
        return this;
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(this.amountMinor, other.amountMinor), this.currency);
    }

    public Money subtract(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(this.amountMinor, other.amountMinor), this.currency);
    }

    /**
     * Formats minor units into major units using the currency's configured exponent
     * (never assuming 2 decimal places).
     */
    public String formatMajor() {
        return BigDecimal.valueOf(amountMinor, currency.minorExponent()).toPlainString()
                + " " + currency.code();
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "Other Money must not be null");
        if (!this.currency.equals(other.currency)) {
            throw new IllegalArgumentException(
                    "Currency mismatch: " + this.currency.code() + " vs " + other.currency.code());
        }
    }
}
