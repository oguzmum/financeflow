package financeflow.portfolio.domain;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.portfolio.domain.ValuationAnalysis.Line;
import financeflow.portfolio.domain.ValuationAnalysis.Status;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;
import org.junit.jupiter.api.Test;

/** Shares, change since the previous valuation and derived price (WP-49). */
class ValuationAnalysisTest {

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    private static Valuation valuation(String date, long cashEuros, Valuation.Line... lines) {
        return new Valuation(1L, 7, LocalDate.parse(date), eur(cashEuros), null, List.of(lines));
    }

    private static Valuation.Line line(long position, long euros) {
        return new Valuation.Line(position, eur(euros), null);
    }

    @Test
    void sharesAddUpToExactlyHundredPercentWithoutTheCash() {
        Valuation v = valuation("2026-10-31", 5_000, line(1, 100), line(2, 100), line(3, 100));

        List<Line> lines = ValuationAnalysis.analyse(v, null, List.of(1L, 2L, 3L));

        assertThat(lines).extracting(Line::sharePermille).containsExactly(334, 333, 333);
        assertThat(v.marketValue()).isEqualTo(eur(5_300));
        assertThat(lines).extracting(Line::change).containsOnlyNulls();
        assertThat(lines).extracting(Line::status).containsOnly(Status.HELD);
    }

    @Test
    void allZeroValuesHaveZeroShares() {
        assertThat(ValuationAnalysis.shares(List.of(Money.ZERO, Money.ZERO))).containsExactly(0, 0);
        assertThat(ValuationAnalysis.shares(List.of())).isEmpty();
    }

    @Property
    void sharesAlwaysAddUpTo1000(
            @ForAll @Size(min = 1, max = 50) List<@LongRange(min = 0, max = 100_000_000) Long> cents) {
        List<Money> values = cents.stream().map(Money::ofCents).toList();
        int sum = ValuationAnalysis.shares(values).stream()
                .mapToInt(Integer::intValue)
                .sum();
        assertThat(sum).isEqualTo(values.stream().anyMatch(Money::isPositive) ? 1000 : 0);
    }

    @Test
    void changeSincePreviousWithNewAndRemovedPositions() {
        Valuation previous = valuation("2026-09-30", 0, line(1, 1_000), line(2, 500), line(3, 200));
        // 2 sold (no line), 3 now 0, 4 new
        Valuation latest = valuation("2026-10-31", 0, line(1, 1_100), line(3, 0), line(4, 300));

        List<Line> lines = ValuationAnalysis.analyse(latest, previous, List.of(4L, 1L, 2L, 3L));

        assertThat(lines).extracting(Line::positionId).containsExactly(4L, 1L, 2L, 3L);
        assertThat(lines)
                .extracting(Line::status)
                .containsExactly(Status.NEW, Status.HELD, Status.REMOVED, Status.HELD);
        assertThat(lines).extracting(Line::change).containsExactly(eur(300), eur(100), eur(-500), eur(-200));
        assertThat(lines).extracting(Line::changePermille).containsExactly(null, 100, -1000, -1000);
        assertThat(lines).extracting(Line::sharePermille).containsExactly(214, 786, 0, 0);
    }

    @Test
    void derivedPriceFromUnits() {
        Valuation v = valuation(
                "2026-10-31",
                0,
                new Valuation.Line(1, Money.ofCents(1_234_567), new BigDecimal("12.5")),
                new Valuation.Line(2, Money.ofCents(100), new BigDecimal("3")));

        List<Line> lines = ValuationAnalysis.analyse(v, null, List.of(1L, 2L));

        assertThat(lines.get(0).price()).isEqualByComparingTo("987.6536");
        assertThat(lines.get(1).price()).isEqualByComparingTo("0.3333");
        assertThat(ValuationAnalysis.price(eur(10), null)).isNull();
    }

    @Test
    void sharesByKeyKeepTheOrder() {
        Map<Long, Money> values = new LinkedHashMap<>();
        values.put(9L, eur(1));
        values.put(3L, eur(2));
        assertThat(ValuationAnalysis.shares(values)).containsExactly(Map.entry(9L, 333), Map.entry(3L, 667));
    }
}
