package com.settlesure.ledger.api;

import java.util.Objects;

/**
 * Describes a currency and its minor-unit decimal exponent
 * (e.g., INR has exponent 2 because 1 INR = 10^2 = 100 paise;
 * JPY has exponent 0; BHD has exponent 3).
 */
public record CurrencyUnit(String code, int minorExponent) {

    public CurrencyUnit {
        Objects.requireNonNull(code, "Currency code must not be null");
        if (!code.matches("[A-Z]{3}")) {
            throw new IllegalArgumentException("Currency code must be 3 uppercase letters: " + code);
        }
        if (minorExponent < 0 || minorExponent > 6) {
            throw new IllegalArgumentException("Minor exponent must be between 0 and 6: " + minorExponent);
        }
    }
}
