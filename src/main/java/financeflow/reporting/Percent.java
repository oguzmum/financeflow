package financeflow.reporting;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Percentages and averages of cents, rounded half up as shown in the UI. */
final class Percent {

    private Percent() {}

    /** {@code part} in percent of {@code whole}, one decimal; {@code null} when {@code whole} is 0. */
    static BigDecimal of(long part, long whole) {
        if (whole == 0) {
            return null;
        }
        return BigDecimal.valueOf(part)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_UP);
    }

    /** {@code sum ÷ count} rounded to whole cents. */
    static long average(long sum, long count) {
        return BigDecimal.valueOf(sum)
                .divide(BigDecimal.valueOf(count), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
