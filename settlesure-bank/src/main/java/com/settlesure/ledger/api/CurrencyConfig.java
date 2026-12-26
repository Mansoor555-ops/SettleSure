package com.settlesure.ledger.api;

import java.util.Map;
import java.util.Objects;

/**
 * Registry of supported currencies and their minor-unit exponents.
 * Avoids hardcoding a 2-decimal assumption across the codebase.
 */
public final class CurrencyConfig {

    public static final CurrencyUnit INR = new CurrencyUnit("INR", 2);
    public static final CurrencyUnit JPY = new CurrencyUnit("JPY", 0);
    public static final CurrencyUnit BHD = new CurrencyUnit("BHD", 3);

    private static final Map<String, CurrencyUnit> REGISTRY = Map.of(
            INR.code(), INR,
            JPY.code(), JPY,
            BHD.code(), BHD
    );

    private CurrencyConfig() {
    }

    public static CurrencyUnit of(String code) {
        Objects.requireNonNull(code, "Currency code must not be null");
        CurrencyUnit unit = REGISTRY.get(code);
        if (unit == null) {
            throw new IllegalArgumentException("Unsupported currency: " + code);
        }
        return unit;
    }
}
