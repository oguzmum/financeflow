package financeflow.migration.domain;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.ImportCoverage.Covered;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Period from the file name, its shape rules and the gap rule (ADR-0013 §2, §3). */
class ImportPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    @Test
    void periodComesFromMoneyManagersFileName() {
        assertThat(ImportPeriod.fromFileName("CASHBOOK_2019-08-01~2026-11-08.csv"))
                .contains(new ImportPeriod(LocalDate.of(2019, 8, 1), LocalDate.of(2026, 11, 8)));
        // a browser's " (1)" for a second download is fine
        assertThat(ImportPeriod.fromFileName("CASHBOOK_2026-11-01~2026-11-30 (1).csv"))
                .isPresent();
        assertThat(ImportPeriod.fromFileName("export.csv")).isEmpty();
        assertThat(ImportPeriod.fromFileName("CASHBOOK_2026-11-31~2026-11-30.csv"))
                .isEmpty();
        assertThat(ImportPeriod.fromFileName("CASHBOOK_2026-12-01~2026-11-30.csv"))
                .isEmpty();
        assertThat(ImportPeriod.fromFileName(null)).isEmpty();
    }

    @Test
    void wholeMonthsExceptTheRunningOne() {
        assertThat(period("2026-11-01", "2026-11-30").shapeProblems(TODAY, false))
                .isEmpty();
        assertThat(period("2026-11-01", "2026-12-06").shapeProblems(TODAY, false))
                .isEmpty();
        assertThat(period("2026-12-01", "2026-12-31").shapeProblems(TODAY, false))
                .isEmpty();
        assertThat(period("2026-11-02", "2026-11-30").shapeProblems(TODAY, false))
                .hasSize(1);
        assertThat(period("2026-10-01", "2026-10-20").shapeProblems(TODAY, false))
                .hasSize(1);
        assertThat(period("2026-12-01", "2027-01-31").shapeProblems(TODAY, false))
                .hasSize(1);
        // the first import (full history) may start on any day
        assertThat(period("2019-08-14", "2026-12-06").shapeProblems(TODAY, true))
                .isEmpty();
    }

    @Test
    void lastMonthNotOverIsIncomplete() {
        assertThat(period("2026-11-01", "2026-11-30").isIncomplete(TODAY)).isFalse();
        assertThat(period("2026-12-01", "2026-12-31").isIncomplete(TODAY)).isTrue();
        assertThat(period("2026-12-01", "2026-12-31").isIncomplete(LocalDate.of(2026, 12, 31)))
                .isTrue();
        assertThat(period("2026-12-01", "2026-12-31").isIncomplete(LocalDate.of(2027, 1, 1)))
                .isFalse();
    }

    @Test
    void gapsAreNamed() {
        List<Covered> earlier = List.of(new Covered(period("2019-08-01", "2026-09-30"), false));

        assertThat(ImportCoverage.problems(earlier, period("2026-10-01", "2026-10-31")))
                .isEmpty();
        assertThat(ImportCoverage.problems(earlier, period("2026-09-01", "2026-10-31")))
                .isEmpty();
        assertThat(ImportCoverage.problems(earlier, period("2026-12-01", "2026-12-31")))
                .singleElement()
                .asString()
                .contains("Oktober 2026, November 2026");
        // before the first import: also a gap
        assertThat(ImportCoverage.problems(earlier, period("2019-01-01", "2019-06-30")))
                .singleElement()
                .asString()
                .contains("Juli 2019");
        assertThat(ImportCoverage.problems(List.of(), period("2026-12-01", "2026-12-31")))
                .isEmpty();
    }

    @Test
    void incompleteMonthMustBeImportedAgain() {
        List<Covered> earlier = List.of(
                new Covered(period("2019-08-01", "2026-10-31"), false),
                new Covered(period("2026-11-01", "2026-11-30"), true));

        assertThat(ImportCoverage.problems(earlier, period("2026-11-01", "2026-12-31")))
                .isEmpty();
        assertThat(ImportCoverage.problems(earlier, period("2026-12-01", "2026-12-31")))
                .singleElement()
                .asString()
                .contains("November 2026", "unvollständig");
        // replacing an old month while November is open is fine
        assertThat(ImportCoverage.problems(earlier, period("2024-03-01", "2024-03-31")))
                .isEmpty();
        assertThat(period("2026-11-01", "2026-12-31").months())
                .containsExactly(YearMonth.of(2026, 11), YearMonth.of(2026, 12));
    }

    private static ImportPeriod period(String from, String to) {
        return new ImportPeriod(LocalDate.parse(from), LocalDate.parse(to));
    }
}
