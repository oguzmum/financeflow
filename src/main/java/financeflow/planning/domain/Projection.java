package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * The balance projection (FR-PRJ-1, ADR-0009 §6, WP-41): today's balance plus the dated movements after today, as a
 * day-by-day running balance, summarized per calendar month. Computed on request, nothing stored.
 *
 * <p>The same calculation serves one account and a sum of accounts: a sum is the day-by-day sum of its accounts'
 * sequences. Inflows and outflows count each movement source (a booking, an occurrence, a day of variable spending)
 * with its net effect on the included accounts, so a transfer between two included accounts nets to zero and appears
 * in neither.
 */
public final class Projection {

    /** The horizons the page offers (WP-41): 6, 12, 24 or 60 calendar months. */
    public static final Set<Integer> HORIZONS = Set.of(6, 12, 24, 60);

    private Projection() {}

    /**
     * One dated change of one account's balance.
     *
     * @param source what caused it; movements with the same source are netted per account set (the two sides of a
     *     transfer)
     * @param amount signed: positive raises the balance
     */
    public record Movement(String source, LocalDate date, long accountId, Money amount) {

        public Movement {
            Objects.requireNonNull(source);
            Objects.requireNonNull(date);
            Objects.requireNonNull(amount);
        }
    }

    /**
     * One calendar month of the projection.
     *
     * @param from first day that counts: tomorrow for the current month, else the 1st
     * @param inflows sum of the sources that raise the balance (positive or zero)
     * @param outflows sum of the sources that lower it (negative or zero)
     * @param lowestBalance the lowest end-of-day balance within {@code [from, to]}
     * @param lowestDate the first day it was reached
     */
    public record Month(
            YearMonth month,
            LocalDate from,
            LocalDate to,
            Money inflows,
            Money outflows,
            Money endBalance,
            Money lowestBalance,
            LocalDate lowestDate) {}

    /**
     * @param today the start: balance at the end of this day
     * @param months one per calendar month of the horizon, oldest first
     */
    public record Result(LocalDate today, Money startBalance, List<Month> months) {

        public Result {
            months = List.copyOf(months);
        }

        public Money endBalance() {
            return months.isEmpty() ? startBalance : months.getLast().endBalance();
        }

        /** The month with the lowest balance of the horizon (the earliest one on a tie). */
        public Month lowest() {
            return months.stream()
                    .min(Comparator.comparing(Month::lowestBalance))
                    .orElseThrow();
        }
    }

    /** The first day after today: the current month runs from there to its end. */
    public static LocalDate start(LocalDate today) {
        return today.plusDays(1);
    }

    /** The last day of the horizon: the end of the {@code months}-th calendar month, counting the current one. */
    public static LocalDate horizonEnd(LocalDate today, int months) {
        return YearMonth.from(start(today)).plusMonths(months - 1L).atEndOfMonth();
    }

    /**
     * The projection of a set of accounts.
     *
     * @param balances balance per account at the end of {@code today}; missing accounts are at 0
     * @param movements dated movements; those of other accounts or outside the horizon are ignored
     */
    public static Result compute(
            LocalDate today,
            int months,
            Collection<Long> accounts,
            Map<Long, Money> balances,
            Collection<Movement> movements) {
        if (months < 1) {
            throw new IllegalArgumentException("months must be positive: " + months);
        }
        Set<Long> included = Set.copyOf(accounts);
        LocalDate first = start(today);
        LocalDate end = horizonEnd(today, months);

        Money balance = Money.ZERO;
        for (long account : included) {
            balance = balance.plus(balances.getOrDefault(account, Money.ZERO));
        }
        Money startBalance = balance;

        // Net per day and source over the included accounts
        Map<LocalDate, Map<String, Money>> byDay = new TreeMap<>();
        for (Movement movement : movements) {
            if (!included.contains(movement.accountId())
                    || movement.date().isBefore(first)
                    || movement.date().isAfter(end)) {
                continue;
            }
            byDay.computeIfAbsent(movement.date(), d -> new HashMap<>())
                    .merge(movement.source(), movement.amount(), Money::plus);
        }

        List<Month> rows = new ArrayList<>();
        for (YearMonth month = YearMonth.from(first);
                !month.isAfter(YearMonth.from(end));
                month = month.plusMonths(1)) {
            LocalDate from = month.atDay(1).isBefore(first) ? first : month.atDay(1);
            LocalDate to = month.atEndOfMonth();
            Money inflows = Money.ZERO;
            Money outflows = Money.ZERO;
            Money lowest = null;
            LocalDate lowestDate = null;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                for (Money net : byDay.getOrDefault(day, Map.of()).values()) {
                    if (net.isPositive()) {
                        inflows = inflows.plus(net);
                    } else {
                        outflows = outflows.plus(net);
                    }
                    balance = balance.plus(net);
                }
                if (lowest == null || balance.compareTo(lowest) < 0) {
                    lowest = balance;
                    lowestDate = day;
                }
            }
            rows.add(new Month(month, from, to, inflows, outflows, balance, lowest, lowestDate));
        }
        return new Result(today, startBalance, rows);
    }
}
