package financeflow.reporting;

import financeflow.shared.Money;
import java.util.List;

/**
 * One row of the year matrix: twelve monthly sums and the year sum.
 *
 * @param months January at index 0
 */
public record Amounts(List<Money> months, Money year) {

    public static final Amounts ZERO = of(new long[13]);

    public Amounts {
        months = List.copyOf(months);
        if (months.size() != 12) {
            throw new IllegalArgumentException("12 months expected, got " + months.size());
        }
    }

    /** @param cents index 0-11 months, 12 the year */
    static Amounts of(long[] cents) {
        return new Amounts(
                java.util.stream.LongStream.of(cents)
                        .limit(12)
                        .mapToObj(Money::ofCents)
                        .toList(),
                Money.ofCents(cents[12]));
    }

    public Money month(int month) {
        return months.get(month - 1);
    }
}
