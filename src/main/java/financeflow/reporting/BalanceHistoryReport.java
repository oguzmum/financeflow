package financeflow.reporting;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.ACCOUNT_MOVEMENT;
import static financeflow.ledger.schema.Tables.BOOKING;

import financeflow.portfolio.PortfolioService;
import financeflow.portfolio.domain.MarketValue;
import financeflow.portfolio.domain.MarketValues;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jooq.CommonTableExpression;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.ResultQuery;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Balance history (WP-43, FR-OV-4): the balance of one account, or of Gesamtvermögen / Liquide / Depots, at every
 * month end. CQRS-lite like the reports (ADR-0005): one SQL query on the ledger's tables, computed on every request,
 * nothing stored.
 *
 * <ul>
 *   <li>The signed movements come from the ledger's {@code account_movement} view, the same source as
 *       {@code LedgerQueries.balances(asOf)}: the ADR-0002 balance rule stays in one place.
 *   <li>Net movement per account and month, a gap-free series of months from the selection's first booking (so a month
 *       without bookings carries the balance forward) and the running total {@code SUM(net) OVER (PARTITION BY account
 *       ORDER BY month)}. The range is cut afterwards, so the balance still includes every earlier booking.
 *   <li>The current month counts up to today ({@code Europe/Berlin}); later bookings belong to the projection.
 *   <li>For a sum, a transfer between two included accounts is in neither inflows nor outflows (it cancels out).
 *   <li>Depots with a valuation (WP-49, ADR-0011 §2) also get their market value at every month end, from
 *       {@code portfolio}'s batch API in one call; {@code endBalance} stays the booked balance.
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class BalanceHistoryReport {

    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final DSLContext dsl;
    private final Clock clock;
    private final PortfolioService portfolio;

    BalanceHistoryReport(DSLContext dsl, ObjectProvider<Clock> clock, PortfolioService portfolio) {
        this.dsl = dsl;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
        this.portfolio = portfolio;
    }

    /** Today in {@code Europe/Berlin}: the last day that counts. */
    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), BERLIN);
    }

    /**
     * One account on its own (main or sub-account, open or closed). A closed account's rows end with the month it was
     * closed in; the range counts back from there.
     *
     * @throws InvalidBalanceHistoryRequest for an unknown account
     */
    public BalanceHistory forAccount(long accountId, TrendRange range) {
        BalanceHistory.Account account = accounts(ACCOUNT.ID.eq(accountId)).stream()
                .findFirst()
                .orElseThrow(() -> new InvalidBalanceHistoryRequest("Das Konto " + accountId + " gibt es nicht."));
        LocalDate today = today();
        int end = index(today);
        if (account.closedOn() != null && index(account.closedOn()) < end) {
            end = index(account.closedOn());
        }
        return compute(account, null, account.scope(), List.of(account), range, today, end);
    }

    /** A sum of the accounts of one scope, closed ones included (ADR-0003: private and business never mixed). */
    public BalanceHistory forGroup(BalanceGroup group, Scope scope, TrendRange range) {
        List<BalanceHistory.Account> included = accounts(ACCOUNT.SCOPE.eq(scope.dbValue())).stream()
                .filter(a -> group.includes(a.kind()))
                .toList();
        LocalDate today = today();
        return compute(null, group, scope, included, range, today, index(today));
    }

    private List<BalanceHistory.Account> accounts(Condition where) {
        return dsl.select(ACCOUNT.ID, ACCOUNT.NAME, ACCOUNT.KIND, ACCOUNT.SCOPE, ACCOUNT.PARENT_ID, ACCOUNT.CLOSED_ON)
                .from(ACCOUNT)
                .where(where)
                .orderBy(ACCOUNT.ID)
                .fetch(r -> new BalanceHistory.Account(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        Scope.valueOf(r.value4().toUpperCase(Locale.ROOT)),
                        r.value5(),
                        r.value6()));
    }

    private BalanceHistory compute(
            BalanceHistory.Account account,
            BalanceGroup group,
            Scope scope,
            List<BalanceHistory.Account> included,
            TrendRange range,
            LocalDate today,
            int end) {
        Set<Long> ids = included.stream().map(BalanceHistory.Account::id).collect(Collectors.toSet());
        Set<Long> brokerage = included.stream()
                .filter(BalanceHistory.Account::brokerage)
                .map(BalanceHistory.Account::id)
                .collect(Collectors.toSet());
        int rangeStart = range == TrendRange.ALL ? Integer.MIN_VALUE : end - range.months() + 1;

        // per month index: [inflows, outflows, corrections, correction count, balance, liquid, brokerage]
        TreeMap<Integer, long[]> sums = new TreeMap<>();
        if (!ids.isEmpty()) {
            monthlyQuery(ids, today, end, rangeStart == Integer.MIN_VALUE ? Integer.MIN_VALUE : rangeStart - 1)
                    .forEach(r -> {
                        long[] s = sums.computeIfAbsent(r.get("idx", Integer.class), k -> new long[7]);
                        long balance = cents(r.get("balance", BigDecimal.class));
                        s[0] += cents(r.get("inflows", BigDecimal.class));
                        s[1] += cents(r.get("outflows", BigDecimal.class));
                        s[2] += cents(r.get("corrections", BigDecimal.class));
                        s[3] += r.get("correction_count", Integer.class);
                        s[4] += balance;
                        s[brokerage.contains(r.get("account_id", Long.class)) ? 6 : 5] += balance;
                    });
        }
        if (sums.isEmpty()) {
            return new BalanceHistory(
                    account, group, scope, range, today, included, null, null, null, null, List.of(), false, false,
                    null, null);
        }

        // The series starts at the selection's first booking month; before it every balance is 0
        // (the query starts at the month before the range, if the selection has bookings before it)
        int first = Math.max(sums.firstKey(), rangeStart);
        long[] before = sums.getOrDefault(first - 1, new long[7]);
        long opening = before[4];
        boolean total = group == BalanceGroup.TOTAL;
        YearMonth openingMonth = month(first - 1);

        int current = index(today);
        LocalDate openingDate = openingMonth.atEndOfMonth();
        List<LocalDate> dates = new ArrayList<>();
        dates.add(openingDate);
        sums.tailMap(first, true).keySet().forEach(k -> dates.add(k == current ? today : month(k).atEndOfMonth()));
        Gains gains = gains(brokerage, dates);

        List<BalanceHistory.Month> months = new ArrayList<>();
        boolean corrections = false;
        long previous = opening;
        for (Map.Entry<Integer, long[]> e : sums.tailMap(first, true).entrySet()) {
            long[] s = e.getValue();
            YearMonth ym = month(e.getKey());
            LocalDate to = e.getKey() == current ? today : ym.atEndOfMonth();
            corrections |= s[3] > 0;
            Gain gain = gains.at(to);
            months.add(new BalanceHistory.Month(
                    ym,
                    to,
                    Money.ofCents(s[0]),
                    Money.ofCents(s[1]),
                    Money.ofCents(s[2]),
                    Money.ofCents(s[4]),
                    Money.ofCents(s[4] - previous),
                    e.getKey() == current,
                    group == BalanceGroup.TOTAL ? Money.ofCents(s[5]) : null,
                    group == BalanceGroup.TOTAL ? Money.ofCents(s[6]) : null,
                    gains.any() ? Money.ofCents(s[4] + gain.cents()) : null,
                    gains.any() && total ? Money.ofCents(s[6] + gain.cents()) : null,
                    gain.valuationDate(),
                    gain.carriedForward()));
            previous = s[4];
        }
        Gain openingGain = gains.at(openingDate);
        return new BalanceHistory(
                account,
                group,
                scope,
                range,
                today,
                included,
                openingDate,
                Money.ofCents(opening),
                total ? Money.ofCents(before[5]) : null,
                total ? Money.ofCents(before[6]) : null,
                months,
                corrections,
                gains.any(),
                gains.any() ? Money.ofCents(opening + openingGain.cents()) : null,
                gains.any() && total ? Money.ofCents(before[6] + openingGain.cents()) : null);
    }

    /**
     * What the depots' market values add to the booked balances on one day: the sum of their gains (market value −
     * booked), the oldest valuation date they are based on, and whether one of them is carried forward.
     */
    private record Gain(long cents, LocalDate valuationDate, boolean carriedForward) {}

    /** @param any an included depot has a valuation: the history shows market values */
    private record Gains(boolean any, Map<LocalDate, Gain> byDate) {

        Gain at(LocalDate date) {
            return byDate.getOrDefault(date, new Gain(0, null, false));
        }
    }

    /** One call to the portfolio module for all depots and dates of the history (ADR-0011 §3, no N+1). */
    private Gains gains(Set<Long> depots, List<LocalDate> dates) {
        if (depots.isEmpty()) {
            return new Gains(false, Map.of());
        }
        MarketValues values = portfolio.marketValues(depots, dates);
        if (depots.stream().noneMatch(values::hasValuations)) {
            return new Gains(false, Map.of());
        }
        Map<LocalDate, Gain> byDate = new HashMap<>();
        for (LocalDate date : dates) {
            long cents = 0;
            LocalDate oldest = null;
            boolean carried = false;
            for (long depot : depots) {
                MarketValue value = values.at(depot, date);
                cents += value.gain().cents();
                if (value.fromValuation()) {
                    oldest = oldest == null || value.asOf().isBefore(oldest) ? value.asOf() : oldest;
                    carried |= value.carriedForward();
                }
            }
            byDate.put(date, new Gain(cents, oldest, carried));
        }
        return new Gains(true, byDate);
    }

    /**
     * One row per included account (with bookings) and month from the selection's first booking month to {@code end}:
     * inflows, outflows, corrections and their count, and the running balance. The window runs over the whole series;
     * only the output is cut to {@code from}. Package-private for the benchmark.
     */
    ResultQuery<Record> monthlyQuery(Set<Long> ids, LocalDate today, int end, int from) {
        Field<Integer> idx = DSL.year(ACCOUNT_MOVEMENT.BOOKING_DATE)
                .mul(DSL.inline(12))
                .plus(DSL.month(ACCOUNT_MOVEMENT.BOOKING_DATE))
                .minus(DSL.inline(1));
        // The raw bigint: the Money converter doesn't apply to aggregates
        Field<Long> amount = DSL.field(ACCOUNT_MOVEMENT.AMOUNT.getQualifiedName(), Long.class);
        Condition correction = BOOKING.KIND.eq("correction");
        // A transfer between two included accounts: both sides are in the selection, so it cancels out
        Condition internal =
                BOOKING.KIND.eq("transfer").and(BOOKING.ACCOUNT_ID.in(ids)).and(BOOKING.TO_ACCOUNT_ID.in(ids));
        Condition flow = correction.not().and(internal.not());

        CommonTableExpression<?> m = DSL.name("m")
                .as(dsl.select(
                                ACCOUNT_MOVEMENT.ACCOUNT_ID.as("account_id"),
                                idx.as("idx"),
                                DSL.sum(amount).as("net"),
                                DSL.sum(amount)
                                        .filterWhere(flow.and(amount.gt(0L)))
                                        .as("inflows"),
                                DSL.sum(amount)
                                        .filterWhere(flow.and(amount.lt(0L)))
                                        .as("outflows"),
                                DSL.sum(amount).filterWhere(correction).as("corrections"),
                                DSL.count().filterWhere(correction).as("correction_count"))
                        .from(ACCOUNT_MOVEMENT)
                        .join(BOOKING)
                        .on(BOOKING.ID.eq(ACCOUNT_MOVEMENT.BOOKING_ID))
                        .where(ACCOUNT_MOVEMENT.ACCOUNT_ID.in(ids))
                        .and(ACCOUNT_MOVEMENT.BOOKING_DATE.le(today))
                        .groupBy(ACCOUNT_MOVEMENT.ACCOUNT_ID, idx));
        Field<Long> mAccount = m.field("account_id", Long.class);
        Field<Integer> mIdx = m.field("idx", Integer.class);

        Table<?> series = DSL.generateSeries(DSL.field(DSL.select(DSL.min(mIdx)).from(m)), DSL.inline(end))
                .as("g", "idx");
        Field<Integer> gIdx = series.field("idx", Integer.class);
        Table<?> accounts =
                DSL.selectDistinct(mAccount.as("account_id")).from(m).asTable("a");
        Field<Long> aAccount = accounts.field("account_id", Long.class);

        BigDecimal zero = BigDecimal.ZERO;
        Table<?> window = dsl.select(
                        aAccount.as("account_id"),
                        gIdx.as("idx"),
                        DSL.coalesce(m.field("inflows", BigDecimal.class), DSL.inline(zero))
                                .as("inflows"),
                        DSL.coalesce(m.field("outflows", BigDecimal.class), DSL.inline(zero))
                                .as("outflows"),
                        DSL.coalesce(m.field("corrections", BigDecimal.class), DSL.inline(zero))
                                .as("corrections"),
                        DSL.coalesce(m.field("correction_count", Integer.class), DSL.inline(0))
                                .as("correction_count"),
                        DSL.sum(DSL.coalesce(m.field("net", BigDecimal.class), DSL.inline(zero)))
                                .over(DSL.partitionBy(aAccount).orderBy(gIdx))
                                .as("balance"))
                .from(accounts)
                .crossJoin(series)
                .leftJoin(m)
                .on(mAccount.eq(aAccount).and(mIdx.eq(gIdx)))
                .asTable("w");
        Field<Integer> wIdx = window.field("idx", Integer.class);
        return dsl.with(m)
                .select(window.fields())
                .from(window)
                .where(wIdx.ge(from))
                .orderBy(wIdx, window.field("account_id"));
    }

    private static int index(LocalDate date) {
        return date.getYear() * 12 + date.getMonthValue() - 1;
    }

    private static YearMonth month(int index) {
        return YearMonth.of(Math.floorDiv(index, 12), Math.floorMod(index, 12) + 1);
    }

    private static long cents(BigDecimal sum) {
        return sum == null ? 0 : sum.longValueExact();
    }
}
