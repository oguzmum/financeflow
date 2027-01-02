package financeflow.planning.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Variable spending (Ø) of one account for the projection (WP-41): the net of its income and expense bookings that no
 * standing order produced, over the last {@value #WINDOW_MONTHS} full calendar months, per month. Groceries, fuel and
 * eating out aren't standing orders; without them the projection of a main account rises far too fast. Transfers
 * don't count. Computed on request, nothing stored.
 *
 * @param monthly signed: negative when the account spends more than it receives besides its standing orders
 * @param months the months the average is based on: {@value #WINDOW_MONTHS}, fewer for a younger account, 0 without
 *     any history (then {@code monthly} is 0)
 * @param basisFrom first month of the basis, {@code null} if {@code months} is 0
 * @param basisTo last month of the basis (the month before the current one), {@code null} if {@code months} is 0
 */
public record VariableSpending(long accountId, Money monthly, int months, YearMonth basisFrom, YearMonth basisTo) {

    public static final int WINDOW_MONTHS = 6;

    /** The first day of the window: the 1st of the month six months before the current one. */
    public static LocalDate windowStart(LocalDate today) {
        return YearMonth.from(today).minusMonths(WINDOW_MONTHS).atDay(1);
    }

    /** The last day of the window: the end of the month before the current one. */
    public static LocalDate windowEnd(LocalDate today) {
        return YearMonth.from(today).minusMonths(1).atEndOfMonth();
    }

    /**
     * @param net net of the account's income and expense bookings in the window that no standing order produced
     * @param firstBooking date of the account's first booking of any kind, {@code null} if it has none; an account
     *     younger than the window is averaged over the months since that booking's month
     */
    public static VariableSpending of(long accountId, Money net, LocalDate firstBooking, LocalDate today) {
        YearMonth windowFrom = YearMonth.from(windowStart(today));
        YearMonth windowTo = YearMonth.from(windowEnd(today));
        if (firstBooking == null || YearMonth.from(firstBooking).isAfter(windowTo)) {
            return new VariableSpending(accountId, Money.ZERO, 0, null, null);
        }
        YearMonth from = YearMonth.from(firstBooking).isAfter(windowFrom) ? YearMonth.from(firstBooking) : windowFrom;
        int months = (int) ChronoUnit.MONTHS.between(from, windowTo) + 1;
        long average = BigDecimal.valueOf(net.cents())
                .divide(BigDecimal.valueOf(months), 0, RoundingMode.HALF_UP)
                .longValueExact();
        return new VariableSpending(accountId, Money.ofCents(average), months, from, windowTo);
    }

    /** The same account with an amount that isn't an average, e.g. the living costs of the repayment plan. */
    public VariableSpending withMonthly(Money amount) {
        return new VariableSpending(accountId, amount, months, basisFrom, basisTo);
    }

    /**
     * The monthly amount spread evenly over the days of each month (largest remainder, ADR-0001 §7), for the days in
     * {@code (today, end]}. The current month gets only the shares of its remaining days, so a dip before the salary
     * stays realistic.
     */
    public List<Projection.Movement> spread(LocalDate today, LocalDate end) {
        List<Projection.Movement> movements = new ArrayList<>();
        if (monthly.isZero()) {
            return movements;
        }
        for (YearMonth month = YearMonth.from(Projection.start(today));
                !month.isAfter(YearMonth.from(end));
                month = month.plusMonths(1)) {
            List<Money> shares = monthly.allocate(Collections.nCopies(month.lengthOfMonth(), 1L));
            for (int day = 1; day <= month.lengthOfMonth(); day++) {
                LocalDate date = month.atDay(day);
                Money share = shares.get(day - 1);
                if (date.isAfter(today) && !date.isAfter(end) && !share.isZero()) {
                    movements.add(
                            new Projection.Movement("variable:" + accountId + ":" + date, date, accountId, share));
                }
            }
        }
        return movements;
    }
}
