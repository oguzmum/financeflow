package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Due-date arithmetic of ADR-0009 §2: from the anchor, last day of the month, leap years, start and end edges. */
class ScheduleTest {

    @Test
    void monthEndAnchorBecomesTheLastDayOfShortMonthsWithoutDrifting() {
        Schedule schedule = new Schedule(parse("2026-01-31"), Interval.MONTHLY, null);

        assertThat(schedule.between(parse("2026-01-01"), parse("2026-06-30")))
                .containsExactly(
                        parse("2026-01-31"),
                        parse("2026-02-28"),
                        parse("2026-03-31"), // computed from the anchor, not from 28.02.
                        parse("2026-04-30"),
                        parse("2026-05-31"),
                        parse("2026-06-30"));
    }

    @Test
    void leapYearGetsThe29th() {
        Schedule monthly = new Schedule(parse("2027-12-31"), Interval.MONTHLY, null);
        assertThat(monthly.between(parse("2028-02-01"), parse("2028-03-31")))
                .containsExactly(parse("2028-02-29"), parse("2028-03-31"));

        Schedule yearly = new Schedule(parse("2028-02-29"), Interval.YEARLY, null);
        assertThat(yearly.between(parse("2028-01-01"), parse("2033-01-01")))
                .containsExactly(
                        parse("2028-02-29"),
                        parse("2029-02-28"),
                        parse("2030-02-28"),
                        parse("2031-02-28"),
                        parse("2032-02-29")); // back to the 29th: computed from the anchor
    }

    @ParameterizedTest
    @CsvSource({
        "MONTHLY,     2026-01-15, 2026-02-15",
        "QUARTERLY,   2026-01-15, 2026-04-15",
        "HALF_YEARLY, 2026-01-15, 2026-07-15",
        "YEARLY,      2026-01-15, 2027-01-15",
        "QUARTERLY,   2025-11-30, 2026-02-28",
        "HALF_YEARLY, 2025-08-31, 2026-02-28",
    })
    void intervals(Interval interval, LocalDate anchor, LocalDate second) {
        Schedule schedule = new Schedule(anchor, interval, null);

        assertThat(schedule.dueDate(0)).isEqualTo(anchor);
        assertThat(schedule.dueDate(1)).isEqualTo(second);
        assertThat(schedule.between(anchor, second)).containsExactly(anchor, second);
    }

    @Test
    void startAndEndAreInclusive() {
        Schedule schedule = new Schedule(parse("2026-03-01"), Interval.MONTHLY, parse("2026-05-01"));

        assertThat(schedule.between(parse("2026-01-01"), parse("2026-12-31")))
                .containsExactly(parse("2026-03-01"), parse("2026-04-01"), parse("2026-05-01"));
        assertThat(schedule.between(parse("2026-03-01"), parse("2026-03-01"))).containsExactly(parse("2026-03-01"));
        assertThat(schedule.between(parse("2026-03-02"), parse("2026-03-31"))).isEmpty();
        assertThat(schedule.between(parse("2026-01-01"), parse("2026-02-28"))).isEmpty(); // before the start
        assertThat(schedule.between(parse("2026-05-02"), parse("2026-12-31"))).isEmpty(); // after the end
    }

    @Test
    void endBetweenTwoDueDatesStopsBeforeIt() {
        Schedule schedule = new Schedule(parse("2026-01-31"), Interval.MONTHLY, parse("2026-03-30"));

        assertThat(schedule.between(parse("2026-01-01"), parse("2026-12-31")))
                .containsExactly(parse("2026-01-31"), parse("2026-02-28"));
    }

    @Test
    void windowFarFromTheAnchorFindsTheRightDates() {
        Schedule schedule = new Schedule(parse("2019-01-31"), Interval.MONTHLY, null);

        assertThat(schedule.between(parse("2026-02-01"), parse("2026-03-31")))
                .containsExactly(parse("2026-02-28"), parse("2026-03-31"));
        assertThat(schedule.between(parse("2026-03-01"), parse("2026-03-01"))).isEmpty();
    }

    @Test
    void isDueDate() {
        Schedule schedule = new Schedule(parse("2026-01-31"), Interval.QUARTERLY, null);

        assertThat(schedule.isDueDate(parse("2026-04-30"))).isTrue();
        assertThat(schedule.isDueDate(parse("2026-04-29"))).isFalse();
        assertThat(schedule.isDueDate(parse("2026-02-28"))).isFalse(); // not a quarter
        assertThat(schedule.isDueDate(parse("2025-10-31"))).isFalse(); // before the anchor
    }

    @Test
    void nextAndLast() {
        Schedule schedule = new Schedule(parse("2026-01-31"), Interval.MONTHLY, parse("2026-06-30"));

        assertThat(schedule.nextAfter(parse("2025-06-01"))).contains(parse("2026-01-31")); // before the start
        assertThat(schedule.nextAfter(parse("2026-01-31"))).contains(parse("2026-02-28"));
        assertThat(schedule.nextAfter(parse("2026-06-30"))).isEmpty(); // ended
        assertThat(schedule.nextAfter(parse("2026-04-15"), 3))
                .containsExactly(parse("2026-04-30"), parse("2026-05-31"), parse("2026-06-30"));
        assertThat(schedule.lastUpTo(parse("2026-03-31"), 6))
                .isEqualTo(List.of(parse("2026-03-31"), parse("2026-02-28"), parse("2026-01-31")));
        assertThat(schedule.lastUpTo(parse("2026-12-31"), 2)).containsExactly(parse("2026-06-30"), parse("2026-05-31"));
    }

    @Test
    void perYear() {
        assertThat(Interval.MONTHLY.perYear()).isEqualTo(12);
        assertThat(Interval.QUARTERLY.perYear()).isEqualTo(4);
        assertThat(Interval.HALF_YEARLY.perYear()).isEqualTo(2);
        assertThat(Interval.YEARLY.perYear()).isEqualTo(1);
    }
}
