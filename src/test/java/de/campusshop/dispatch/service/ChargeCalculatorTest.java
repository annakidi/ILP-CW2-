package de.campusshop.dispatch.service;

import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** unit test charge = (baseFee + pricePerKg x weightKg) x (1 + fuel), HALF_UP, 2 dp. */
class ChargeCalculatorTest {

    private final ChargeCalculator calculator = new ChargeCalculator();

    private static Tariff tariff(String baseFee, String pricePerKg, String fuel) {
        return new Tariff("TRF-X", "Test", new BigDecimal(baseFee), new BigDecimal(pricePerKg), new BigDecimal(fuel));
    }

    private BigDecimal charge(String baseFee, String pricePerKg, String fuel, String weightKg) {
        return calculator.charge(tariff(baseFee, pricePerKg, fuel), new BigDecimal(weightKg));
    }

    @ParameterizedTest(name = "base {0}, {1}/kg, fuel {2}, {3} kg -> {4}")
    @CsvSource({
            "4.50, 1.20, 0.10, 2.5, 8.25",    // spec worked example
            "6.00, 2.00, 0.15, 0.8, 8.74",    // spec worked example
            "5.00, 2.00, 0.00, 1.5, 8.00",    // no fuel surcharge
            "12.00, 0.60, 0.08, 10, 19.44"    // heavier parcel
    })
    void computesTheFormula(String base, String perKg, String fuel, String weight, String expected) {
        assertThat(charge(base, perKg, fuel, weight)).isEqualByComparingTo(expected);
    }

    @Test
    void exactHalfRoundsUp() {
        // 0.05 x 0.1 = 0.005 -> HALF_UP gives 0.01 (HALF_EVEN would wrongly give 0.00)
        assertThat(charge("0.00", "0.05", "0.00", "0.1")).isEqualByComparingTo("0.01");
        // 1.00 + 1.00 x 0.005 = 1.005 -> 1.01
        assertThat(charge("1.00", "1.00", "0.00", "0.005")).isEqualByComparingTo("1.01");
    }

    @Test
    void justBelowHalfRoundsDown() {
        // 0.049 x 0.1 = 0.0049 -> 0.00
        assertThat(charge("0.00", "0.049", "0.00", "0.1")).isEqualByComparingTo("0.00");
    }

    @Test
    void fuelSurchargeIsAppliedBeforeRounding() {
        // 10.00 x 1.0125 = 10.1250 -> 10.13
        assertThat(charge("10.00", "0.00", "0.0125", "1")).isEqualByComparingTo("10.13");
    }

    @Test
    void doesNotRoundIntermediateValues() {
        // exact: 0.335 x 1.5 = 0.5025 -> 0.50. Rounding 0.335 to 0.34 first would give 0.51.
        assertThat(charge("0.00", "0.335", "0.50", "1")).isEqualByComparingTo("0.50");
    }

    @Test
    void resultAlwaysHasTwoDecimals() {
        BigDecimal result = charge("5", "0", "0", "1");
        assertThat(result.scale()).isEqualTo(2);
        assertThat(result.toPlainString()).isEqualTo("5.00");
    }
}
