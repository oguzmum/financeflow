package financeflow.shared;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * An exact EUR value in integer cents (ADR-0001). Immutable; there is no {@code double} anywhere.
 *
 * <p>Signed on purpose: balances, sums and differences can be zero or negative. A booking's <em>amount</em> is always
 * positive (glossary "Betrag"); that rule lives where amounts are created (DB {@code CHECK}, booking service), see
 * {@link #isPositive()}.
 *
 * <p>Arithmetic throws {@link ArithmeticException} on {@code long} overflow instead of wrapping around silently.
 */
public record Money(long cents) implements Comparable<Money> {

    public static final Money ZERO = new Money(0);

    public static Money ofCents(long cents) {
        return new Money(cents);
    }

    public static Money sum(Iterable<Money> values) {
        Money total = ZERO;
        for (Money value : values) {
            total = total.plus(value);
        }
        return total;
    }

    public Money plus(Money other) {
        return new Money(Math.addExact(cents, other.cents));
    }

    public Money minus(Money other) {
        return new Money(Math.subtractExact(cents, other.cents));
    }

    public Money negate() {
        return new Money(Math.negateExact(cents));
    }

    public boolean isPositive() {
        return cents > 0;
    }

    public boolean isNegative() {
        return cents < 0;
    }

    public boolean isZero() {
        return cents == 0;
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(cents, other.cents);
    }

    /**
     * Splits this value by ratios with the largest remainder method (ADR-0001 §7): every share is rounded down to whole
     * cents, then the leftover cents go one each to the shares with the largest fractional remainder, ties broken by
     * list order.
     *
     * <p>Invariant: the shares always add up to this value. Example: 100,00 € by {@code 1, 1, 1} → 33,34 + 33,33 +
     * 33,33.
     *
     * @param ratios non-negative weights, at least one of them positive (e.g. percentages in basis points)
     * @return one share per ratio, in the same order
     */
    public List<Money> allocate(List<Long> ratios) {
        if (ratios.isEmpty()) {
            throw new IllegalArgumentException("ratios must not be empty");
        }
        if (ratios.stream().anyMatch(ratio -> ratio < 0)) {
            throw new IllegalArgumentException("ratios must not be negative: " + ratios);
        }
        // BigInteger: total * ratio can exceed long even when the result fits
        BigInteger ratioSum = ratios.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
        if (ratioSum.signum() == 0) {
            throw new IllegalArgumentException("at least one ratio must be positive: " + ratios);
        }

        BigInteger total = BigInteger.valueOf(cents);
        List<Long> shares = new ArrayList<>(ratios.size());
        List<BigInteger> remainders = new ArrayList<>(ratios.size());
        long allocated = 0;
        for (long ratio : ratios) {
            BigInteger[] divRem = floorDivMod(total.multiply(BigInteger.valueOf(ratio)), ratioSum);
            long share = divRem[0].longValueExact();
            shares.add(share);
            remainders.add(divRem[1]);
            allocated += share;
        }

        // Rounding down leaves 0 <= leftover < ratios.size() cents
        long leftover = cents - allocated;
        IntStream.range(0, ratios.size())
                .boxed()
                .sorted(Comparator.comparing(remainders::get).reversed()) // stable sort: ties keep list order
                .limit(leftover)
                .forEach(i -> shares.set(i, shares.get(i) + 1));

        return shares.stream().map(Money::ofCents).toList();
    }

    /** Division rounding towards negative infinity, so negative values are also "rounded down" with a remainder >= 0. */
    private static BigInteger[] floorDivMod(BigInteger dividend, BigInteger divisor) {
        BigInteger[] divRem = dividend.divideAndRemainder(divisor);
        if (divRem[1].signum() < 0) {
            return new BigInteger[] {divRem[0].subtract(BigInteger.ONE), divRem[1].add(divisor)};
        }
        return divRem;
    }

    /** Debug representation only; for display use {@link MoneyFormat#format(Money)}. */
    @Override
    public String toString() {
        return cents + " ct";
    }
}
