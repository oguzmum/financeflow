package financeflow.reporting;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;

import financeflow.ledger.schema.tables.Category;
import java.time.LocalDate;
import org.jooq.Condition;

/**
 * The one filter every read model of this module uses (the year matrix, its drill-down and the statistics), so a
 * number on one page and the matching number on another can't drift apart:
 *
 * <ul>
 *   <li>only {@code income} / {@code expense} bookings, on a category of the same kind (FR-IE-5);
 *   <li>private and business separated by the account's scope (FR-ACC-5, Q14);
 *   <li>a date range, half-open ({@code from} inclusive, {@code to} exclusive), each end optional.
 * </ul>
 *
 * Expects {@code BOOKING} joined with {@code ACCOUNT} and the booked-on category as {@code c}.
 */
final class ReportFilter {

    private ReportFilter() {}

    /**
     * @param kind {@code null} for income and expenses together
     * @param from first day, or {@code null}
     * @param to first day after the range, or {@code null}
     */
    static Condition base(ReportKind kind, Scope scope, LocalDate from, LocalDate to, Category c) {
        Condition condition = kind == null
                ? BOOKING.KIND
                        .in(ReportKind.INCOME.dbValue(), ReportKind.EXPENSE.dbValue())
                        .and(c.KIND.eq(BOOKING.KIND))
                : BOOKING.KIND.eq(kind.dbValue()).and(c.KIND.eq(kind.dbValue()));
        condition = condition.and(ACCOUNT.SCOPE.eq(scope.dbValue()));
        if (from != null) {
            condition = condition.and(BOOKING.BOOKING_DATE.ge(from));
        }
        if (to != null) {
            condition = condition.and(BOOKING.BOOKING_DATE.lt(to));
        }
        return condition;
    }

    /**
     * A year or one of its months, optionally only up to a day (the statistics' cut-off at today).
     *
     * @param until last day that counts, or {@code null}
     */
    static Condition period(ReportKind kind, Scope scope, int year, Integer month, LocalDate until, Category c) {
        LocalDate from = month == null ? LocalDate.of(year, 1, 1) : LocalDate.of(year, month, 1);
        LocalDate to = month == null ? from.plusYears(1) : from.plusMonths(1);
        return base(kind, scope, from, earlier(to, until), c);
    }

    /** The exclusive end: {@code to}, or the day after {@code until} if that is earlier. */
    static LocalDate earlier(LocalDate to, LocalDate until) {
        if (until == null) {
            return to;
        }
        LocalDate afterUntil = until.plusDays(1);
        return to == null || afterUntil.isBefore(to) ? afterUntil : to;
    }
}
