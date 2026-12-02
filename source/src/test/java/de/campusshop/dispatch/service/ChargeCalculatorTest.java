package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;


class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    private static Tariff tariff(String baseFee, String pricePerKg, String surcharge) {
        return new Tariff("TRF-T", "Test", new BigDecimal(baseFee), new BigDecimal(pricePerKg), new BigDecimal(surcharge));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            // name,                                         baseFee, pricePerKg, surcharge, weightKg, expected
            "worked example TRF-1 at 2.5 kg,                  4.50,    1.20,       0.10,      2.5,      8.25",
            "worked example TRF-2 at 0.8 kg,                  6.00,    2.00,       0.15,      0.8,      8.74",
            "raw 1.005 rounds up to 1.01 (HALF_EVEN gives 1.00), 1.00, 0.01,       0,         0.5,      1.01",
            "raw 1.004 rounds down to 1.00,                   1.00,    0.01,       0,         0.4,      1.00",
            "raw 2.345 rounds up to 2.35 (HALF_EVEN gives 2.34), 2.00, 0.69,       0,         0.5,      2.35",
            "zero surcharge leaves the subtotal unchanged,   3.00,    1.00,       0,         2,        5.00",
            "smallest weight 0.001 kg,                        3.00,    0.80,       0.05,      0.001,    3.15",
            "large weight 1000 kg,                            12.00,   0.60,       0.08,      1000,     660.96"
    })
    void chargeMatchesFormulaRoundedHalfUp(String name, String baseFee, String pricePerKg, String surcharge,
                                           String weightKg, String expected) {
        BigDecimal charge = calculator.charge(tariff(baseFee, pricePerKg, surcharge), new BigDecimal(weightKg));
        assertThat(charge).isEqualByComparingTo(expected);
    }

    @Test
    void chargeAlwaysHasTwoDecimalPlaces() {
        BigDecimal charge = calculator.charge(tariff("3.00", "1.00", "0"), new BigDecimal("2"));

        assertThat(charge.scale()).isEqualTo(2);

        assertThat(charge.toPlainString()).isEqualTo("5.00");
    }
}
