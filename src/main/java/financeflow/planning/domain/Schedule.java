package financeflow.planning.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The due dates of a standing order (ADR-0009 §2).
 *
 * <ul>
 *   <li>Due date <i>n</i> = {@code anchor} + <i>n</i> × interval, always computed from the anchor, never from the
 *       previous due date. So 31.01. → 28.02. (29.02. in leap years) → 31.03. → 30.04.: a short month doesn't shift
 *       the following ones.
 *   <li>If the anchor's day doesn't exist in a month, the last day of that month ({@link LocalDate#plusMonths} does
 *       exactly that).
 *   <li>No due dates after {@code endDate} (inclusive).
 * </ul>
 *
 * @param endDate {@code null} if the order doesn't end
 */
public record Schedule(LocalDate anchor, Interval interval, LocalDate endDate) {

    public Schedule {
        Objects.requireNonNull(anchor);
        Objects.requireNonNull(interval);
    }

    /** Due date number {@code n} (0 = the anchor), ignoring the end date. */
    public LocalDate dueDate(long n) {
        return anchor.plusMonths(n * interval.months());
    }

    /** All due dates in {@code [from, to]}, oldest first. */
    public List<LocalDate> between(LocalDate from, LocalDate to) {
        LocalDate last = endDate != null && endDate.isBefore(to) ? endDate : to;
        List<LocalDate> dates = new ArrayList<>();
        if (last.isBefore(anchor) || last.isBefore(from)) {
            return dates;
        }
        // Start a little before the first candidate: the month count between anchor and from can be one too high
        // when the anchor's day is clamped (31.01. → 28.02.)
        long n =
                from.isAfter(anchor) ? Math.max(0, ChronoUnit.MONTHS.between(anchor, from) / interval.months() - 1) : 0;
        for (LocalDate date = dueDate(n); !date.isAfter(last); date = dueDate(++n)) {
            if (!date.isBefore(from)) {
                dates.add(date);
            }
        }
        return dates;
    }

    public boolean isDueDate(LocalDate date) {
        return between(date, date).contains(date);
    }

    /** The first due date after {@code date}, if there is one before the end date. */
    public Optional<LocalDate> nextAfter(LocalDate date) {
        if (date.isBefore(anchor)) {
            return endDate != null && endDate.isBefore(anchor) ? Optional.empty() : Optional.of(anchor);
        }
        // Two due dates are never more than one interval apart, so the next one lies in this window
        LocalDate from = date.plusDays(1);
        List<LocalDate> dates = between(from, from.plusMonths(interval.months()));
        return dates.isEmpty() ? Optional.empty() : Optional.of(dates.getFirst());
    }

    /** The last {@code count} due dates up to {@code date} (inclusive), newest first. */
    public List<LocalDate> lastUpTo(LocalDate date, int count) {
        List<LocalDate> dates = new ArrayList<>(between(anchor, date));
        List<LocalDate> last = new ArrayList<>(dates.subList(Math.max(0, dates.size() - count), dates.size()));
        return last.reversed();
    }

    /** The next {@code count} due dates after {@code date}, oldest first. */
    public List<LocalDate> nextAfter(LocalDate date, int count) {
        List<LocalDate> dates = new ArrayList<>();
        LocalDate cursor = date;
        while (dates.size() < count) {
            Optional<LocalDate> next = nextAfter(cursor);
            if (next.isEmpty()) {
                break;
            }
            dates.add(next.get());
            cursor = next.get();
        }
        return dates;
    }
}
