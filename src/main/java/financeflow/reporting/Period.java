package financeflow.reporting;

import java.time.LocalDate;
import java.util.stream.IntStream;

/**
 * A range of whole calendar years, both ends included (WP-54, F6): "Gesamt" is the first year with data until the
 * current year, "Zeitraum" any from–to.
 */
public record Period(int from, int to) {

    /** More would be a typo, not a period: the year picker only offers years with data. */
    static final int MAX_YEARS = 100;

    /** @throws InvalidStatisticsRequest for {@code from > to} or a range beyond {@value #MAX_YEARS} years */
    public Period {
        if (from > to) {
            throw new InvalidStatisticsRequest("Der Zeitraum beginnt nach seinem Ende (" + from + "–" + to + ").");
        }
        if (to - from >= MAX_YEARS) {
            throw new InvalidStatisticsRequest("Ein Zeitraum umfasst höchstens " + MAX_YEARS + " Jahre.");
        }
    }

    public LocalDate firstDay() {
        return LocalDate.of(from, 1, 1);
    }

    /** The first day after the period. */
    public LocalDate end() {
        return LocalDate.of(to + 1, 1, 1);
    }

    public int length() {
        return to - from + 1;
    }

    public boolean contains(int year) {
        return year >= from && year <= to;
    }

    /** The years, oldest first. */
    public IntStream years() {
        return IntStream.rangeClosed(from, to);
    }

    /** The last day that counts: today, or 31 December of {@code to} if that is earlier. */
    public LocalDate cutoff(LocalDate today) {
        LocalDate last = end().minusDays(1);
        return today.isBefore(last) ? today : last;
    }
}
