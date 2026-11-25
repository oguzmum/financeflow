package financeflow.planning.domain;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

/** Compound interest with monthly rates (FR-ETF-3) against hand-computed values and the closed formula. */
class CompoundInterestTest {

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    @Test
    void handComputedValues() {
        // 1.000 € at 12 % p.a., no rate: after one year exactly 1.120 € (effective monthly rate)
        assertThat(CompoundInterest.compute(eur(1000), 120, Money.ZERO)
                        .atYear(1)
                        .value())
                .isEqualTo(eur(1120));
        // 100 € per month at 12 % p.a.: m = 1,12^(1/12) − 1 = 0,0094887929…; 100 × (1,12 − 1) / m = 1.264,65 €
        CompoundInterest.YearValue year =
                CompoundInterest.compute(Money.ZERO, 120, eur(100)).atYear(1);
        assertThat(year.value()).isEqualTo(Money.ofCents(126_465));
        assertThat(year.paidIn()).isEqualTo(eur(1200));
        assertThat(year.gain()).isEqualTo(Money.ofCents(6_465));
        // The screen design's example: 18.400 € start, 500 € per month, 7 % p.a., 3 years
        assertThat(CompoundInterest.compute(eur(18_400), 70, eur(500)).atYear(3).value())
                .isEqualTo(Money.ofCents(4_244_150));
    }

    @Test
    void zeroReturnIsStartPlusRates() {
        CompoundInterest result = CompoundInterest.compute(eur(18_400), 0, Money.ofCents(50_001));
        for (int years : CompoundInterest.HORIZONS) {
            Money expected = eur(18_400).plus(Money.ofCents(50_001L * 12 * years));
            assertThat(result.atYear(years).value()).isEqualTo(expected);
            assertThat(result.atYear(years).gain()).isEqualTo(Money.ZERO);
        }
    }

    @Test
    void negativeReturnLosesMoney() {
        CompoundInterest result = CompoundInterest.compute(eur(10_000), -100, eur(100));
        // a start capital alone: exactly −10 % per year
        assertThat(CompoundInterest.compute(eur(10_000), -100, Money.ZERO)
                        .atYear(1)
                        .value())
                .isEqualTo(eur(9_000));
        assertThat(result.atYear(40).gain().isNegative()).isTrue();
        assertThat(result.atYear(40).value()).isEqualTo(closedFormula(eur(10_000), -100, eur(100), 480));
    }

    @Test
    void fortyYearsHaveYearlyValuesFrom0To40() {
        CompoundInterest result = CompoundInterest.compute(eur(18_400), 70, eur(500));
        assertThat(result.yearly()).hasSize(41);
        assertThat(result.atYear(0).value()).isEqualTo(eur(18_400));
        assertThat(result.atYear(40).paidIn()).isEqualTo(eur(18_400 + 500 * 480));
        assertThat(result.atYear(40).value()).isEqualTo(closedFormula(eur(18_400), 70, eur(500), 480));
    }

    @Property
    void matchesTheClosedFormulaWithinOneCent(
            @ForAll @LongRange(min = 0, max = 100_000_000) long start,
            @ForAll @IntRange(min = -100, max = 200) int returnPermille,
            @ForAll @LongRange(min = 0, max = 1_000_000) long rate) {
        CompoundInterest result = CompoundInterest.compute(Money.ofCents(start), returnPermille, Money.ofCents(rate));
        for (int years : CompoundInterest.HORIZONS) {
            Money expected = closedFormula(Money.ofCents(start), returnPermille, Money.ofCents(rate), years * 12);
            long deviation = Math.abs(result.atYear(years).value().cents() - expected.cents());
            assertThat(deviation).isLessThanOrEqualTo(1);
        }
    }

    /** FV = S·(1+m)^n + R·((1+m)^n − 1)/m, or S + n·R for m = 0. */
    private static Money closedFormula(Money start, int returnPermille, Money rate, int months) {
        MathContext mc = new MathContext(50);
        BigDecimal m = CompoundInterest.monthlyRate(returnPermille);
        BigDecimal s = BigDecimal.valueOf(start.cents());
        BigDecimal r = BigDecimal.valueOf(rate.cents());
        BigDecimal value;
        if (m.signum() == 0) {
            value = s.add(r.multiply(BigDecimal.valueOf(months)));
        } else {
            BigDecimal growth = BigDecimal.ONE.add(m).pow(months, mc);
            value = s.multiply(growth, mc)
                    .add(r.multiply(growth.subtract(BigDecimal.ONE), mc).divide(m, mc), mc);
        }
        return Money.ofCents(value.setScale(0, RoundingMode.HALF_UP).longValueExact());
    }
}
