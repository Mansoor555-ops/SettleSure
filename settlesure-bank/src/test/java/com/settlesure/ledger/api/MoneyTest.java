package com.settlesure.ledger.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MoneyTest {

    @Test
    void addsAndSubtractsExactInrPaise() {
        Money a = Money.inrPaise(10_050); // 100.50 INR
        Money b = Money.inrPaise(250);    // 2.50 INR

        assertThat(a.add(b)).isEqualTo(Money.inrPaise(10_300));
        assertThat(a.subtract(b)).isEqualTo(Money.inrPaise(9_800));
        assertThat(a.formatMajor()).isEqualTo("100.50 INR");
    }

    @Test
    void formatsZeroAndThreeDecimalCurrenciesUsingConfiguredExponent() {
        Money yen = Money.ofMinor(500, "JPY");
        Money dinar = Money.ofMinor(1005, "BHD");

        assertThat(yen.formatMajor()).isEqualTo("500 JPY");
        assertThat(dinar.formatMajor()).isEqualTo("1.005 BHD");
    }

    @Test
    void rejectsMismatchedCurrencies() {
        Money inr = Money.inrPaise(100);
        Money jpy = Money.ofMinor(100, "JPY");

        assertThatThrownBy(() -> inr.add(jpy))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Currency mismatch");
    }

    @Test
    void detectsLongOverflowInsteadOfSilentWrapAround() {
        Money max = Money.inrPaise(Long.MAX_VALUE);
        Money one = Money.inrPaise(1);

        assertThatThrownBy(() -> max.add(one))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void rejectsNonPositiveWhenPositiveRequired() {
        assertThatThrownBy(() -> Money.inrPaise(0).requirePositive())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Money.inrPaise(-50).requirePositive())
                .isInstanceOf(IllegalArgumentException.class);
    }
}
