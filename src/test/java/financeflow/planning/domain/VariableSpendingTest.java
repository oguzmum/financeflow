package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Variable spending (Ø) of WP-41: the average over the last 6 full months and its spread over the days. */
class VariableSpendingTest {

    private static final LocalDate TODAY = parse("2026-11-18");

    @Test
    void theWindowIsTheLastSixFullMonths() {
        assertThat(VariableSpending.windowStart(TODAY)).isEqualTo(parse("2026-05-01"));
        assertThat(VariableSpending.windowEnd(TODAY)).isEqualTo(parse("2026-10-31"));
    }

    @Test
    void averageOverSixMonths() {
        VariableSpending v = VariableSpending.of(1, Money.ofCents(-487_440), parse("2020-01-01"), TODAY);

        assertThat(v.monthly()).isEqualTo(Money.ofCents(-81_240));
        assertThat(v.months()).isEqualTo(6);
        assertThat(v.basisFrom()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(v.basisTo()).isEqualTo(YearMonth.of(2026, 10));
    }

    @Test
    void aYoungerAccountIsAveragedOverFewerMonths() {
        VariableSpending v = VariableSpending.of(1, Money.ofCents(-30_000), parse("2026-09-20"), TODAY);

        assertThat(v.months()).isEqualTo(2);
        assertThat(v.monthly()).isEqualTo(Money.ofCents(-15_000));
        assertThat(v.basisFrom()).isEqualTo(YearMonth.of(2026, 9));
    }

    @Test
    void noHistoryMeansZero() {
        assertThat(VariableSpending.of(1, Money.ZERO, null, TODAY).months()).isZero();
        VariableSpending onlyThisMonth = VariableSpending.of(1, Money.ZERO, parse("2026-11-02"), TODAY);
        assertThat(onlyThisMonth.months()).isZero();
        assertThat(onlyThisMonth.monthly()).isEqualTo(Money.ZERO);
        assertThat(onlyThisMonth.basisFrom()).isNull();
    }

    @Test
    void roundsHalfUpToTheCent() {
        assertThat(VariableSpending.of(1, Money.ofCents(-100), parse("2020-01-01"), TODAY)
                        .monthly())
                .isEqualTo(Money.ofCents(-17)); // −16,67 ct
    }

    @Test
    void spreadEvenlyOverTheDaysOfEachMonthFromTomorrow() {
        VariableSpending v = new VariableSpending(1, Money.ofCents(-30_000), 6, null, null);

        List<Projection.Movement> movements = v.spread(TODAY, parse("2026-12-31"));

        // November: only the 12 days from the 19th, 100,00 € each; December: 31 days sharing 300,00 €
        List<Projection.Movement> november =
                movements.stream().filter(m -> m.date().getMonthValue() == 11).toList();
        assertThat(november).hasSize(12);
        assertThat(november.getFirst().date()).isEqualTo(parse("2026-11-19"));
        assertThat(Money.sum(november.stream().map(Projection.Movement::amount).toList()))
                .isEqualTo(Money.ofCents(-12_000));
        List<Money> december = movements.stream()
                .filter(m -> m.date().getMonthValue() == 12)
                .map(Projection.Movement::amount)
                .toList();
        assertThat(december).hasSize(31);
        assertThat(Money.sum(december)).isEqualTo(Money.ofCents(-30_000));
        assertThat(movements).allMatch(m -> m.accountId() == 1);
    }

    @Test
    void zeroSpreadsNothing() {
        assertThat(new VariableSpending(1, Money.ZERO, 0, null, null).spread(TODAY, parse("2027-10-31")))
                .isEmpty();
    }
}
