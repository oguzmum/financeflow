package financeflow.portfolio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** Rules of the position list and of a valuation (WP-49). */
class HoldingsTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-11-25");
    private static final Map<Long, Holdings.EtfRef> ETFS =
            Map.of(5L, new Holdings.EtfRef(5, "Welt-ETF", "IE00B4L5Y983"));

    private static void assertViolation(ThrowingCallable call, String field, String message) {
        assertThatThrownBy(call)
                .isInstanceOf(PortfolioViolation.class)
                .hasMessageContaining(message)
                .extracting(e -> ((PortfolioViolation) e).field())
                .isEqualTo(field);
    }

    private static Position position(Long id, String name) {
        return new Position(id, name, null, null, false);
    }

    @Test
    void linkedEtfFillsInNameAndIsin() {
        List<Position> checked = Holdings.checkPositions(
                List.of(
                        new Position(null, " ", null, 5L, false),
                        new Position(null, " Apple ", "us 0378331005", null, false)),
                Set.of(),
                Set.of(),
                ETFS);

        assertThat(checked.get(0)).isEqualTo(new Position(null, "Welt-ETF", "IE00B4L5Y983", 5L, false));
        assertThat(checked.get(1)).isEqualTo(new Position(null, "Apple", "US0378331005", null, false));
    }

    @Test
    void positionListRules() {
        assertViolation(
                () -> Holdings.checkPositions(
                        List.of(position(null, "A"), position(null, "a")), Set.of(), Set.of(), ETFS),
                "positions[1].name",
                "gibt es schon");
        assertViolation(
                () -> Holdings.checkPositions(List.of(position(null, "")), Set.of(), Set.of(), ETFS),
                "positions[0].name",
                "Namen");
        assertViolation(
                () -> Holdings.checkPositions(
                        List.of(new Position(null, "A", "IE00B4L5Y984", null, false)), Set.of(), Set.of(), ETFS),
                "positions[0].isin",
                "keine gültige ISIN");
        assertViolation(
                () -> Holdings.checkPositions(
                        List.of(new Position(null, "A", null, 5L, false), new Position(null, "B", null, 5L, false)),
                        Set.of(),
                        Set.of(),
                        ETFS),
                "positions[1].savingsPlanEtfId",
                "schon mit einer anderen Position");
        assertViolation(
                () -> Holdings.checkPositions(
                        List.of(new Position(null, "A", null, 99L, false)), Set.of(), Set.of(), ETFS),
                "positions[0].savingsPlanEtfId",
                "gibt es im Sparplan nicht");
        assertViolation(
                () -> Holdings.checkPositions(List.of(position(3L, "A")), Set.of(1L), Set.of(), ETFS),
                "positions[0].id",
                "gibt es nicht mehr");
        List<Position> fiftyOne = new ArrayList<>(
                IntStream.range(0, 51).mapToObj(i -> position(null, "P" + i)).toList());
        assertViolation(() -> Holdings.checkPositions(fiftyOne, Set.of(), Set.of(), ETFS), "positions", "Höchstens 50");
        assertThat(Holdings.checkPositions(fiftyOne.subList(0, 50), Set.of(), Set.of(), ETFS))
                .hasSize(50);
    }

    @Test
    void aPositionWithLinesCanBeArchivedButNotRemoved() {
        assertViolation(
                () -> Holdings.checkPositions(List.of(position(1L, "A")), Set.of(1L, 2L), Set.of(2L), ETFS),
                "positions",
                "archivieren");
        assertThat(Holdings.checkPositions(
                        List.of(position(1L, "A"), new Position(2L, "B", null, null, true)),
                        Set.of(1L, 2L),
                        Set.of(2L),
                        ETFS))
                .hasSize(2);
        assertThat(Holdings.checkPositions(List.of(position(2L, "B")), Set.of(1L, 2L), Set.of(2L), ETFS))
                .hasSize(1);
    }

    private static Valuation valuation(String date, Valuation.Line... lines) {
        return new Valuation(null, 7, date == null ? null : LocalDate.parse(date), Money.ZERO, null, List.of(lines));
    }

    private static Valuation.Line line(long position, long cents, String units) {
        return new Valuation.Line(position, Money.ofCents(cents), units == null ? null : new BigDecimal(units));
    }

    @Test
    void valuationRules() {
        Map<Long, Position> positions = Map.of(1L, position(1L, "Welt"), 2L, new Position(2L, "Alt", null, null, true));
        Valuation previousWithAlt = valuation("2026-09-30", line(2, 100, null));

        Holdings.checkValuation(valuation("2026-11-25", line(1, 0, "1.123456")), TODAY, positions, null, Set.of());
        Holdings.checkValuation(valuation("2026-10-31", line(2, 0, null)), TODAY, positions, previousWithAlt, Set.of());

        assertViolation(
                () -> Holdings.checkValuation(valuation("2026-11-26"), TODAY, positions, null, Set.of()),
                "date",
                "Zukunft");
        assertViolation(
                () -> Holdings.checkValuation(valuation(null), TODAY, positions, null, Set.of()), "date", "Datum");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31"), TODAY, positions, null, Set.of(LocalDate.parse("2026-10-31"))),
                "date",
                "31.10.2026 gibt es schon");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(9, 1, null)), TODAY, positions, null, Set.of()),
                "lines[0].positionId",
                "gehört nicht zu diesem Depot");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(1, 1, null), line(1, 2, null)), TODAY, positions, null, Set.of()),
                "lines[1].positionId",
                "zweimal");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(2, 1, null)), TODAY, positions, null, Set.of()),
                "lines[0].positionId",
                "archiviert");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(1, -1, null)), TODAY, positions, null, Set.of()),
                "lines[0].value",
                "negativ");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(1, 1, "0")), TODAY, positions, null, Set.of()),
                "lines[0].units",
                "größer als 0");
        assertViolation(
                () -> Holdings.checkValuation(
                        valuation("2026-10-31", line(1, 1, "1.1234567")), TODAY, positions, null, Set.of()),
                "lines[0].units",
                "6 Nachkommastellen");
    }
}
