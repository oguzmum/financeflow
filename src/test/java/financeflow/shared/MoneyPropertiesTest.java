package financeflow.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;

/** Properties of {@link Money} and {@link MoneyFormat} that must hold for every input, not just the examples. */
class MoneyPropertiesTest {

    /** Up to 10 billion euros either way: far beyond any real value, small enough that sums can't overflow. */
    private static final long LIMIT = 1_000_000_000_000L;

    // --- allocation (ADR-0001 §7) ------------------------------------------------------------------------------------

    @Property
    void allocationNeverLosesOrCreatesACent(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long cents, @ForAll("ratios") List<Long> ratios) {
        List<Money> shares = Money.ofCents(cents).allocate(ratios);

        assertThat(shares).hasSameSizeAs(ratios);
        assertThat(Money.sum(shares)).isEqualTo(Money.ofCents(cents));
    }

    @Property
    void eachShareIsWithinOneCentOfItsExactValue(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long cents, @ForAll("ratios") List<Long> ratios) {
        List<Money> shares = Money.ofCents(cents).allocate(ratios);
        BigDecimal ratioSum =
                BigDecimal.valueOf(ratios.stream().mapToLong(Long::longValue).sum());

        for (int i = 0; i < ratios.size(); i++) {
            BigDecimal exact = BigDecimal.valueOf(cents)
                    .multiply(BigDecimal.valueOf(ratios.get(i)))
                    .divide(ratioSum, 20, RoundingMode.HALF_UP);
            BigDecimal deviation =
                    BigDecimal.valueOf(shares.get(i).cents()).subtract(exact).abs();
            assertThat(deviation).isLessThan(BigDecimal.ONE);
        }
    }

    @Property
    void zeroRatioAlwaysGetsZero(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long cents, @ForAll("ratios") List<Long> ratios) {
        List<Long> withZero = new ArrayList<>(ratios);
        withZero.add(0L);

        assertThat(Money.ofCents(cents).allocate(withZero).getLast()).isEqualTo(Money.ZERO);
    }

    @Property
    void equalRatiosDifferByAtMostOneCent(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long cents, @ForAll @LongRange(min = 1, max = 50) long n) {
        List<Money> shares = Money.ofCents(cents).allocate(Collections.nCopies((int) n, 1L));

        long max = shares.stream().mapToLong(Money::cents).max().orElseThrow();
        long min = shares.stream().mapToLong(Money::cents).min().orElseThrow();
        assertThat(max - min).isLessThanOrEqualTo(1);
    }

    @Provide
    Arbitrary<List<Long>> ratios() {
        // Basis points (10000 = 100 %) cover percentages like 33,33 %; at least one ratio positive
        return Arbitraries.longs()
                .between(0, 10_000)
                .list()
                .ofMinSize(1)
                .ofMaxSize(12)
                .filter(list -> list.stream().anyMatch(ratio -> ratio > 0));
    }

    // --- arithmetic --------------------------------------------------------------------------------------------------

    @Property
    void plusAndMinusAreInverse(
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long a,
            @ForAll @LongRange(min = -LIMIT, max = LIMIT) long b) {
        Money x = Money.ofCents(a);
        Money y = Money.ofCents(b);

        assertThat(x.plus(y).minus(y)).isEqualTo(x);
        assertThat(x.plus(y)).isEqualTo(y.plus(x));
        assertThat(x.minus(y)).isEqualTo(y.minus(x).negate());
    }

    @Property
    void sumIsIndependentOfOrder(@ForAll @Size(max = 20) List<@LongRange(min = -LIMIT, max = LIMIT) Long> cents) {
        List<Money> values = cents.stream().map(Money::ofCents).toList();

        assertThat(Money.sum(values)).isEqualTo(Money.sum(values.reversed()));
    }

    // --- formatting & parsing ----------------------------------------------------------------------------------------

    @Property
    void formatRoundTripsThroughTheCsvParser(@ForAll @LongRange(min = 1, max = LIMIT) long cents) {
        // The CSV has no thousands separator and no currency sign; strip those, the rest is the same number
        String formatted = MoneyFormat.format(Money.ofCents(cents));
        String csvStyle = formatted.replace(".", "").replace(MoneyFormat.NO_BREAK_SPACE + "€", "");

        assertThat(MoneyFormat.parseCsvAmount(csvStyle)).isEqualTo(Money.ofCents(cents));
    }

    @Property
    void floatArtifactsRoundToTheNearestCent(
            @ForAll @LongRange(min = 1, max = LIMIT) long cents,
            @ForAll @LongRange(min = -9999, max = 9999) long noise) {
        // e.g. 790 ct + noise 9 → "7,90000000000009" (noise at the 14th decimal, like Money Manager's float errors)
        BigDecimal value = BigDecimal.valueOf(cents, 2).add(BigDecimal.valueOf(noise, 14));
        String text = value.toPlainString().replace('.', ',');

        assertThat(MoneyFormat.parseCsvAmount(text)).isEqualTo(Money.ofCents(cents));
    }
}
