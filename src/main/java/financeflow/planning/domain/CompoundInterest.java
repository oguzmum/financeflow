package financeflow.planning.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Compound interest with a monthly savings rate (FR-ETF-3), the "Rentenendwert, nachschüssig": the rate is paid in at
 * the end of each month. The return p.a. is turned into the effective monthly rate {@code m = (1 + r)^(1/12) − 1}, so
 * twelve months at {@code m} give exactly {@code r}. After month k: {@code value(k) = value(k−1) × (1 + m) + rate}.
 *
 * <p>No taxes, costs, inflation or rate increase. Computed in {@code BigDecimal} (34 significant digits) on cents;
 * each value is rounded half-up to whole cents once, when it leaves the calculation (ADR-0001 §6).
 *
 * @param yearly the value at the end of each year 0 (the start capital) to {@link #MAX_YEARS}
 */
public record CompoundInterest(Money start, int returnPermille, Money rate, List<YearValue> yearly) {

    /** The horizons of the comparison table (FR-ETF-3). */
    public static final List<Integer> HORIZONS = List.of(3, 5, 10, 15, 30, 40);

    public static final int MAX_YEARS = 40;

    /** Expected return p.a. in ‰: −10,0 % to 20,0 %. */
    public static final int MIN_RETURN_PERMILLE = -100;

    public static final int MAX_RETURN_PERMILLE = 200;

    private static final MathContext PRECISION = MathContext.DECIMAL128;

    /**
     * @param value end value after {@code year} years
     * @param paidIn start capital plus all rates paid in until then
     */
    public record YearValue(int year, Money value, Money paidIn) {

        /** End value − paid in; negative with a negative return. */
        public Money gain() {
            return value.minus(paidIn);
        }
    }

    public CompoundInterest {
        yearly = List.copyOf(yearly);
    }

    /**
     * @param start start capital, ≥ 0
     * @param returnPermille expected return p.a. in ‰, {@value #MIN_RETURN_PERMILLE} to {@value #MAX_RETURN_PERMILLE}
     * @param rate monthly savings rate, ≥ 0
     */
    public static CompoundInterest compute(Money start, int returnPermille, Money rate) {
        if (start.isNegative() || rate.isNegative()) {
            throw new IllegalArgumentException("start and rate must not be negative: " + start + ", " + rate);
        }
        if (returnPermille < MIN_RETURN_PERMILLE || returnPermille > MAX_RETURN_PERMILLE) {
            throw new IllegalArgumentException("return out of range: " + returnPermille);
        }
        BigDecimal growth = BigDecimal.ONE.add(monthlyRate(returnPermille));
        BigDecimal monthly = BigDecimal.valueOf(rate.cents());
        BigDecimal value = BigDecimal.valueOf(start.cents());

        List<YearValue> yearly = new ArrayList<>(MAX_YEARS + 1);
        yearly.add(new YearValue(0, start, start));
        for (int month = 1; month <= MAX_YEARS * 12; month++) {
            value = value.multiply(growth, PRECISION).add(monthly, PRECISION);
            if (month % 12 == 0) {
                Money paidIn = start.plus(Money.ofCents(Math.multiplyExact(rate.cents(), month)));
                yearly.add(new YearValue(month / 12, toCents(value), paidIn));
            }
        }
        return new CompoundInterest(start, returnPermille, rate, yearly);
    }

    /**
     * {@code m = (1 + r)^(1/12) − 1}, from a {@code double} with 16 significant digits: enough for cents over 480
     * months. Computed as {@code expm1(log1p(r) / 12)}, which is the same value without losing digits to the
     * subtraction of 1.
     */
    public static BigDecimal monthlyRate(int returnPermille) {
        if (returnPermille == 0) {
            return BigDecimal.ZERO;
        }
        double m = Math.expm1(Math.log1p(returnPermille / 1000.0) / 12);
        return new BigDecimal(m, new MathContext(16, RoundingMode.HALF_EVEN));
    }

    public YearValue atYear(int year) {
        return yearly.get(year);
    }

    private static Money toCents(BigDecimal cents) {
        return Money.ofCents(cents.setScale(0, RoundingMode.HALF_UP).longValueExact());
    }
}
