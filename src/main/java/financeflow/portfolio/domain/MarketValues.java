package financeflow.portfolio.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Market values of many depots at many dates (ADR-0011 §2), computed in one go from the valuation totals and the
 * booked balance timelines, so a report needs one ledger query per request instead of one per month (no N+1).
 */
public final class MarketValues {

    private final Map<Long, Map<LocalDate, MarketValue>> values;
    private final Set<Long> withValuations;

    private MarketValues(Map<Long, Map<LocalDate, MarketValue>> values, Set<Long> withValuations) {
        this.values = values;
        this.withValuations = withValuations;
    }

    /**
     * @param accounts the depots to compute
     * @param dates the days to compute (end of day)
     * @param valuations per depot: market value of each valuation by its date; depots without valuations are missing
     * @param booked per account: booked balance after each day with bookings ({@code LedgerQueries.balanceTimelines})
     */
    public static MarketValues compute(
            Collection<Long> accounts,
            Collection<LocalDate> dates,
            Map<Long, NavigableMap<LocalDate, Money>> valuations,
            Map<Long, NavigableMap<LocalDate, Money>> booked) {
        Map<Long, Map<LocalDate, MarketValue>> values = new HashMap<>();
        for (long account : accounts) {
            NavigableMap<LocalDate, Money> timeline = booked.getOrDefault(account, new TreeMap<>());
            NavigableMap<LocalDate, Money> own = valuations.getOrDefault(account, new TreeMap<>());
            Map<LocalDate, MarketValue> perDate = new HashMap<>();
            for (LocalDate date : dates) {
                perDate.put(date, at(account, date, own, timeline));
            }
            values.put(account, perDate);
        }
        return new MarketValues(values, Set.copyOf(valuations.keySet()));
    }

    /**
     * The market value of one depot at the end of {@code date}.
     *
     * @param valuations the depot's valuation totals by date
     * @param booked the depot's booked balance timeline
     */
    public static MarketValue at(
            long account,
            LocalDate date,
            NavigableMap<LocalDate, Money> valuations,
            NavigableMap<LocalDate, Money> booked) {
        Money balance = bookedAt(booked, date);
        Map.Entry<LocalDate, Money> latest = valuations.floorEntry(date);
        if (latest == null) {
            return MarketValue.booked(account, date, balance);
        }
        Money atValuation = bookedAt(booked, latest.getKey());
        Money value = latest.getValue().plus(balance.minus(atValuation));
        return new MarketValue(account, date, value, balance, latest.getKey(), atValuation);
    }

    /** The booked balance at the end of {@code date}: the last entry up to it, 0 before the first booking. */
    public static Money bookedAt(NavigableMap<LocalDate, Money> timeline, LocalDate date) {
        Map.Entry<LocalDate, Money> entry = timeline.floorEntry(date);
        return entry == null ? Money.ZERO : entry.getValue();
    }

    /** @throws IllegalArgumentException for an account or date that wasn't computed */
    public MarketValue at(long account, LocalDate date) {
        MarketValue value = values.getOrDefault(account, Map.of()).get(date);
        if (value == null) {
            throw new IllegalArgumentException("not computed: account " + account + " at " + date);
        }
        return value;
    }

    /** Whether the depot has at least one valuation (at any date). */
    public boolean hasValuations(long account) {
        return withValuations.contains(account);
    }

    /** Sum of the market values of {@code accounts} at {@code date}. */
    public Money sum(Collection<Long> accounts, LocalDate date) {
        return Money.sum(accounts.stream().map(a -> at(a, date).value()).toList());
    }
}
