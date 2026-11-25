package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.planning.domain.Projection.Movement;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The day-by-day projection of WP-41, from given balances and movements. */
class ProjectionTest {

    private static final long GIRO = 1;
    private static final long NOTGROSCHEN = 2;
    private static final long DEPOT = 3;
    private static final LocalDate TODAY = parse("2026-11-18");

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    private static Movement move(String source, String date, long account, long euros) {
        return new Movement(source, parse(date), account, eur(euros));
    }

    @Test
    void monthsAreCalendarMonthsAndTheCurrentOneStartsTomorrow() {
        Projection.Result result = Projection.compute(TODAY, 12, List.of(GIRO), Map.of(GIRO, eur(100)), List.of());

        assertThat(result.months()).hasSize(12);
        assertThat(result.months().getFirst().month()).isEqualTo(YearMonth.of(2026, 11));
        assertThat(result.months().getFirst().from()).isEqualTo(parse("2026-11-19"));
        assertThat(result.months().getFirst().to()).isEqualTo(parse("2026-11-30"));
        assertThat(result.months().getLast().month()).isEqualTo(YearMonth.of(2027, 10));
        assertThat(Projection.horizonEnd(TODAY, 12)).isEqualTo(parse("2027-10-31"));
        // flat line: no movement, the lowest balance is the first day
        assertThat(result.endBalance()).isEqualTo(eur(100));
        assertThat(result.lowest().lowestDate()).isEqualTo(parse("2026-11-19"));
    }

    @Test
    void onTheLastDayOfAMonthTheHorizonStartsWithTheNextMonth() {
        Projection.Result result = Projection.compute(parse("2026-11-30"), 6, List.of(GIRO), Map.of(), List.of());

        assertThat(result.months().getFirst().month()).isEqualTo(YearMonth.of(2026, 12));
        assertThat(result.months().getFirst().from()).isEqualTo(parse("2026-12-01"));
        assertThat(result.months()).hasSize(6);
    }

    @Test
    void lowestBalanceWithinAMonthShowsTheDipBeforeTheSalary() {
        List<Movement> movements = List.of(
                move("insurance", "2026-12-01", GIRO, -900),
                move("rent", "2026-12-03", GIRO, -800),
                move("salary", "2026-12-28", GIRO, 2_500));

        Projection.Month december = Projection.compute(TODAY, 6, List.of(GIRO), Map.of(GIRO, eur(1_000)), movements)
                .months()
                .get(1);

        assertThat(december.inflows()).isEqualTo(eur(2_500));
        assertThat(december.outflows()).isEqualTo(eur(-1_700));
        assertThat(december.endBalance()).isEqualTo(eur(1_800));
        assertThat(december.lowestBalance()).isEqualTo(eur(-700));
        assertThat(december.lowestDate()).isEqualTo(parse("2026-12-03"));
    }

    @Test
    void movementsOutsideTheHorizonOrOfOtherAccountsAreIgnored() {
        List<Movement> movements = List.of(
                move("past", "2026-11-18", GIRO, -1),
                move("other", "2026-11-20", NOTGROSCHEN, -1),
                move("late", "2027-05-01", GIRO, -1));

        Projection.Result result = Projection.compute(TODAY, 6, List.of(GIRO), Map.of(GIRO, eur(5)), movements);

        assertThat(result.endBalance()).isEqualTo(eur(5));
    }

    @Test
    void aTransferCountsOnBothSidesAndCancelsOutInASum() {
        List<Movement> movements =
                List.of(move("t", "2026-12-01", GIRO, -300), move("t", "2026-12-01", NOTGROSCHEN, 300));
        Map<Long, Money> balances = Map.of(GIRO, eur(1_000), NOTGROSCHEN, eur(2_000));

        Projection.Month giro = Projection.compute(TODAY, 6, List.of(GIRO), balances, movements)
                .months()
                .get(1);
        Projection.Month saving = Projection.compute(TODAY, 6, List.of(NOTGROSCHEN), balances, movements)
                .months()
                .get(1);
        Projection.Month both = Projection.compute(TODAY, 6, List.of(GIRO, NOTGROSCHEN), balances, movements)
                .months()
                .get(1);

        assertThat(giro.outflows()).isEqualTo(eur(-300));
        assertThat(giro.endBalance()).isEqualTo(eur(700));
        assertThat(saving.inflows()).isEqualTo(eur(300));
        assertThat(saving.endBalance()).isEqualTo(eur(2_300));
        assertThat(both.inflows()).isEqualTo(Money.ZERO);
        assertThat(both.outflows()).isEqualTo(Money.ZERO);
        assertThat(both.endBalance()).isEqualTo(eur(3_000));
    }

    @Test
    void aSumIsTheDayByDaySumOfItsAccounts() {
        // Giro dips on the 5th, the Depot only rises on the 20th: the sum's lowest is on the 5th
        List<Movement> movements = List.of(
                move("a", "2026-12-05", GIRO, -500),
                move("b", "2026-12-20", DEPOT, 1_000),
                move("c", "2026-12-25", GIRO, 400));
        Map<Long, Money> balances = Map.of(GIRO, eur(600), DEPOT, eur(100));

        Projection.Month december = Projection.compute(TODAY, 6, List.of(GIRO, DEPOT), balances, movements)
                .months()
                .get(1);

        assertThat(december.lowestBalance()).isEqualTo(eur(200));
        assertThat(december.lowestDate()).isEqualTo(parse("2026-12-05"));
        assertThat(december.endBalance()).isEqualTo(eur(1_600));
    }

    @Test
    void theLowestMonthOfTheHorizonIsTheEarliestOnATie() {
        List<Movement> movements = List.of(move("a", "2026-12-10", GIRO, -100), move("b", "2027-01-10", GIRO, 0));

        Projection.Result result = Projection.compute(TODAY, 6, List.of(GIRO), Map.of(GIRO, eur(100)), movements);

        assertThat(result.lowest().month()).isEqualTo(YearMonth.of(2026, 12));
        assertThat(result.lowest().lowestBalance()).isEqualTo(Money.ZERO);
    }

    @Test
    void theHorizonMustBePositive() {
        assertThatThrownBy(() -> Projection.compute(TODAY, 0, List.of(GIRO), Map.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
