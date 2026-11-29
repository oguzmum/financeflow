package financeflow.planning.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Checks and German text of the decimal inputs of the car cost calculator (rates, prices, consumption). */
final class Decimals {

    private Decimals() {}

    /**
     * @param label German subject of the message, e.g. "Der Zins"
     * @return {@code value} with exactly {@code scale} decimals
     */
    static BigDecimal check(BigDecimal value, String field, String label, int scale, BigDecimal min, BigDecimal max) {
        CarCostViolation.require(value != null, field, label + " fehlt.");
        CarCostViolation.require(
                value.compareTo(min) >= 0 && value.compareTo(max) <= 0,
                field,
                label + " muss zwischen " + german(min) + " und " + german(max) + " liegen.");
        CarCostViolation.require(
                value.stripTrailingZeros().scale() <= scale,
                field,
                label + " hat höchstens " + scale + (scale == 1 ? " Nachkommastelle." : " Nachkommastellen."));
        return value.setScale(scale, RoundingMode.UNNECESSARY);
    }

    /** Like {@link #check} for an optional value: {@code null} stays {@code null}. */
    static BigDecimal checkOptional(
            BigDecimal value, String field, String label, int scale, BigDecimal min, BigDecimal max) {
        return value == null ? null : check(value, field, label, scale, min, max);
    }

    /** {@code 3.990} → {@code "3,99"}, {@code 20} → {@code "20"}. */
    static String german(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        return stripped.toPlainString().replace('.', ',');
    }

    /** ‰ as % with one decimal where needed: {@code 200} → {@code "20"}, {@code 205} → {@code "20,5"}. */
    static String permilleAsPercent(int permille) {
        return german(BigDecimal.valueOf(permille, 1));
    }
}
