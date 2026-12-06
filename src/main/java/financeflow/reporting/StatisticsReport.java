package financeflow.reporting;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.schema.tables.Category;
import financeflow.reporting.YearStatistics.Change;
import financeflow.reporting.YearStatistics.Comparison;
import financeflow.reporting.YearStatistics.ComparisonCostType;
import financeflow.reporting.YearStatistics.ComparisonMain;
import financeflow.reporting.YearStatistics.ComparisonRow;
import financeflow.reporting.YearStatistics.CostTypeShare;
import financeflow.reporting.YearStatistics.KeyFigure;
import financeflow.reporting.YearStatistics.KeyFigures;
import financeflow.reporting.YearStatistics.MainShare;
import financeflow.reporting.YearStatistics.Monthly;
import financeflow.reporting.YearStatistics.Shares;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record1;
import org.jooq.Record3;
import org.jooq.Record6;
import org.jooq.ResultQuery;
import org.jooq.Table;
import org.jooq.TableOnConditionStep;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dynamic statistics (FR-IE-6, WP-44): year comparison, shares, averages, savings rate and trends. Like the year matrix
 * (WP-25) CQRS-lite (ADR-0005): SQL on ledger's tables straight into view models, computed on every request, nothing
 * stored.
 *
 * <ul>
 *   <li>The filter is {@link ReportFilter#base}, the same as the matrix and its drill-down, plus a cut-off: bookings
 *       dated after today ({@code Europe/Berlin}) don't count.
 *   <li>The current year counts up to today and is compared with the whole previous year: no year-to-date cut of the
 *       previous year, no extrapolation.
 *   <li>Ø per month only over full months; the moving average is a window frame over the months before the range too.
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class StatisticsReport {

    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static final Collator GERMAN = Collator.getInstance(Locale.GERMAN);
    private static final int YEAR = 12; // index of the year sum in a long[13]

    private final DSLContext dsl;
    private final Clock clock;

    StatisticsReport(DSLContext dsl, ObjectProvider<Clock> clock) {
        this.dsl = dsl;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    /** Today in {@code Europe/Berlin}: the last day that counts. */
    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), BERLIN);
    }

    // --- year: comparison, shares, key figures ---------------------------------------------------------------------

    /**
     * Y against Y−1.
     *
     * @throws InvalidStatisticsRequest for a year without data (the year picker's years, FR-IE-3)
     */
    public YearStatistics year(ReportKind kind, Scope scope, int year) {
        if (!hasBookings(scope, year)) {
            throw new InvalidStatisticsRequest("Für " + year + " gibt es keine Einnahmen oder Ausgaben.");
        }
        LocalDate today = today();
        boolean current = year == today.getYear();
        LocalDate yearEnd = LocalDate.of(year, 12, 31);
        LocalDate cutoff = today.isBefore(yearEnd) ? today : yearEnd;

        Sums sums = comparisonSums(kind, scope, year, today);
        Map<Integer, Totals> totals = yearTotals(scope, LocalDate.of(year - 1, 1, 1), today.plusDays(1));
        LocalDate first = firstBooking(scope, today);
        List<CategoryRow> categories = categories(kind);

        int lastMonth = cutoff.getYear() < year ? 0 : cutoff.getMonthValue();
        List<Money> monthsY = new ArrayList<>();
        List<Money> monthsPrev = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            if (i < lastMonth) {
                monthsY.add(Money.ofCents(sums.total.current[i]));
            }
            monthsPrev.add(Money.ofCents(sums.total.previous[i]));
        }

        return new YearStatistics(
                year,
                kind,
                scope,
                current,
                cutoff,
                totals.containsKey(year - 1),
                keyFigures(year, totals, first, today),
                comparison(kind, sums, categories),
                new Monthly(monthsY, monthsPrev),
                shares(kind, sums, categories));
    }

    /** The year has income or expenses in this scope, at any date: the years of the year picker (FR-IE-3). */
    private boolean hasBookings(Scope scope, int year) {
        Category c = CATEGORY.as("c");
        return dsl.fetchExists(DSL.selectOne()
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .where(ReportFilter.base(null, scope, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1), c)));
    }

    /**
     * One query for both years: {@code SUM(...) FILTER (WHERE year = Y)} and {@code FILTER (WHERE year = Y−1)}, grouped
     * like the matrix by {@code ROLLUP(cost type, main, category), ROLLUP(month)}.
     */
    ResultQuery<?> comparisonQuery(ReportKind kind, Scope scope, int year, LocalDate today) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Field<Integer> bookingYear = DSL.year(BOOKING.BOOKING_DATE);
        Field<Integer> month = DSL.month(BOOKING.BOOKING_DATE);
        Field<Long> cents = cents();
        Condition where = ReportFilter.base(
                kind,
                scope,
                LocalDate.of(year - 1, 1, 1),
                ReportFilter.earlier(LocalDate.of(year + 1, 1, 1), today),
                c);
        return dsl.select(
                        m.COST_TYPE,
                        m.ID,
                        c.ID,
                        month,
                        DSL.sum(cents).filterWhere(bookingYear.eq(year)).as("current"),
                        DSL.sum(cents).filterWhere(bookingYear.eq(year - 1)).as("previous"),
                        DSL.grouping(m.COST_TYPE).as("g_cost_type"),
                        DSL.grouping(m.ID).as("g_main"),
                        DSL.grouping(c.ID).as("g_category"),
                        DSL.grouping(month).as("g_month"))
                .from(joined(c, m))
                .where(where)
                .groupBy(DSL.rollup(m.COST_TYPE, m.ID, c.ID), DSL.rollup(month));
    }

    private Sums comparisonSums(ReportKind kind, Scope scope, int year, LocalDate today) {
        Sums sums = new Sums();
        comparisonQuery(kind, scope, year, today).forEach(r -> {
            BigDecimal current = r.get("current", BigDecimal.class);
            BigDecimal previous = r.get("previous", BigDecimal.class);
            if (current == null && previous == null) {
                return; // the grand-total grouping set of an empty result
            }
            Pair target;
            if (r.get("g_category", Integer.class) == 0) {
                target = sums.categories.computeIfAbsent(r.get(2, Long.class), k -> new Pair());
            } else if (r.get("g_main", Integer.class) == 0) {
                target = sums.mains.computeIfAbsent(r.get(1, Long.class), k -> new Pair());
            } else if (r.get("g_cost_type", Integer.class) == 0) {
                target = sums.costTypes.computeIfAbsent(CostType.ofDb(r.get(0, String.class)), k -> new Pair());
            } else {
                target = sums.total;
            }
            int index = r.get("g_month", Integer.class) == 1 ? YEAR : r.get(3, Integer.class) - 1;
            target.current[index] = current == null ? 0 : current.longValueExact();
            target.previous[index] = previous == null ? 0 : previous.longValueExact();
        });
        return sums;
    }

    private static Comparison comparison(ReportKind kind, Sums sums, List<CategoryRow> tree) {
        Map<Long, List<CategoryRow>> subsByMain = new HashMap<>();
        tree.stream()
                .filter(c -> c.parentId() != null)
                .forEach(c -> subsByMain
                        .computeIfAbsent(c.parentId(), k -> new ArrayList<>())
                        .add(c));

        List<ComparisonMain> mains = new ArrayList<>();
        for (CategoryRow main : tree) {
            if (main.parentId() != null || !sums.mains.containsKey(main.id())) {
                continue;
            }
            List<ComparisonRow> rows = new ArrayList<>();
            if (sums.categories.containsKey(main.id())) {
                rows.add(new ComparisonRow(
                        main.id(),
                        null,
                        main.archived(),
                        sums.categories.get(main.id()).change()));
            }
            for (CategoryRow sub : subsByMain.getOrDefault(main.id(), List.of())) {
                Pair pair = sums.categories.get(sub.id());
                if (pair != null) {
                    rows.add(new ComparisonRow(sub.id(), sub.name(), sub.archived() || main.archived(), pair.change()));
                }
            }
            rows.sort(Comparator.comparing((ComparisonRow r) -> r.values().change(), BY_SIZE)
                    .thenComparing(r -> r.name() == null ? "" : r.name(), GERMAN));
            mains.add(new ComparisonMain(
                    main.id(),
                    main.name(),
                    main.archived(),
                    CostType.ofDb(main.costType()),
                    sums.mains.get(main.id()).change(),
                    rows));
        }
        mains.sort(Comparator.comparing((ComparisonMain m) -> m.values().change(), BY_SIZE)
                .thenComparing(ComparisonMain::name, GERMAN));

        List<ComparisonCostType> costTypes = new ArrayList<>();
        if (kind == ReportKind.EXPENSE) {
            for (CostType costType : CostType.values()) {
                costTypes.add(new ComparisonCostType(
                        costType,
                        sums.costTypes.getOrDefault(costType, new Pair()).change()));
            }
        }
        return new Comparison(mains, costTypes, sums.total.change());
    }

    /** Largest absolute amount first. */
    private static final Comparator<Money> BY_SIZE =
            Comparator.comparingLong((Money m) -> Math.abs(m.cents())).reversed();

    private static Shares shares(ReportKind kind, Sums sums, List<CategoryRow> tree) {
        long total = sums.total.current[YEAR];
        List<CategoryRow> mains =
                tree.stream().filter(c -> c.parentId() == null).toList();
        List<MainShare> shares = new ArrayList<>();
        for (CategoryRow main : mains) {
            Pair pair = sums.mains.get(main.id());
            if (pair != null && pair.current[YEAR] != 0) {
                long amount = pair.current[YEAR];
                shares.add(new MainShare(
                        main.id(),
                        main.name(),
                        CostType.ofDb(main.costType()),
                        Money.ofCents(amount),
                        share(amount, total)));
            }
        }
        shares.sort(Comparator.comparing(MainShare::amount).reversed().thenComparing(MainShare::name, GERMAN));
        List<CostTypeShare> costTypes = new ArrayList<>();
        if (kind == ReportKind.EXPENSE) {
            for (CostType costType : CostType.values()) {
                long amount = sums.costTypes.getOrDefault(costType, new Pair()).current[YEAR];
                costTypes.add(new CostTypeShare(costType, Money.ofCents(amount), share(amount, total)));
            }
        }
        return new Shares(Money.ofCents(total), shares, costTypes);
    }

    private static BigDecimal share(long amount, long total) {
        return total <= 0 ? BigDecimal.ZERO.setScale(1) : Percent.of(amount, total);
    }

    private KeyFigures keyFigures(int year, Map<Integer, Totals> totals, LocalDate first, LocalDate today) {
        Totals y = totals.getOrDefault(year, Totals.NONE);
        Totals p = totals.getOrDefault(year - 1, Totals.NONE);
        int months = monthBasis(year, first, today);
        int previousMonths = monthBasis(year - 1, first, today);
        return new KeyFigures(
                months,
                previousMonths,
                figure(y.income, p.income, months, previousMonths),
                figure(y.expense, p.expense, months, previousMonths),
                figure(y.fixed, p.fixed, months, previousMonths),
                figure(y.variable, p.variable, months, previousMonths),
                savingsRate(y.income, y.expense),
                savingsRate(p.income, p.expense));
    }

    /**
     * Months a year's sum is divided by: 12 for a past year, the full months before the running one for the current
     * year; the scope's first year counts from the month of its first booking. 0 when there is nothing to divide.
     */
    static int monthBasis(int year, LocalDate first, LocalDate today) {
        if (first == null || year < first.getYear() || year > today.getYear()) {
            return 0;
        }
        int from = year == first.getYear() ? first.getMonthValue() : 1;
        int to = year == today.getYear() ? today.getMonthValue() - 1 : 12;
        return Math.max(0, to - from + 1);
    }

    private static KeyFigure figure(long sum, long previousSum, int months, int previousMonths) {
        return new KeyFigure(
                Money.ofCents(sum),
                Money.ofCents(previousSum),
                months == 0 ? null : Money.ofCents(Percent.average(sum, months)),
                previousMonths == 0 ? null : Money.ofCents(Percent.average(previousSum, previousMonths)));
    }

    private static BigDecimal savingsRate(long income, long expense) {
        return income <= 0 ? null : Percent.of(income - expense, income);
    }

    // --- a period (WP-54) ------------------------------------------------------------------------------------------

    /**
     * Sums, Ø per month and per year, savings rate, year totals and shares of both kinds over a period, up to today.
     * The Ø divides the sums of the full months by their number: the running month is in the sums, not in the Ø.
     */
    public PeriodStatistics period(Scope scope, Period period) {
        LocalDate today = today();
        LocalDate end = ReportFilter.earlier(period.end(), today);
        LocalDate runningMonth = today.withDayOfMonth(1);
        LocalDate fullEnd = runningMonth.isBefore(end) ? runningMonth : end;

        // one pass: per year, kind and main category, the sum and the sum of the full months
        Map<Integer, long[]> byYear = new TreeMap<>(); // income, expense, fixed, variable
        long[] full = new long[4];
        Map<ReportKind, Map<Long, Long>> mainSums = new HashMap<>();
        periodQuery(scope, period.firstDay(), end, fullEnd).forEach(r -> {
            ReportKind kind = ReportKind.EXPENSE.dbValue().equals(r.value2()) ? ReportKind.EXPENSE : ReportKind.INCOME;
            long sum = cents(r.value5());
            long fullSum = cents(r.value6());
            long[] year = byYear.computeIfAbsent(r.value1(), k -> new long[4]);
            for (int i : totalIndexes(kind, CostType.ofDb(r.value4()))) {
                year[i] += sum;
                full[i] += fullSum;
            }
            mainSums.computeIfAbsent(kind, k -> new HashMap<>()).merge(r.value3(), sum, Long::sum);
        });
        long[] sum = new long[4];
        byYear.values().forEach(y -> {
            for (int i = 0; i < 4; i++) {
                sum[i] += y[i];
            }
        });
        LocalDate first = firstBooking(scope, today);
        int months = period.years().map(y -> monthBasis(y, first, today)).sum();

        List<SavingsRateYear> years = period.years()
                .filter(y -> y <= today.getYear())
                .mapToObj(y -> {
                    long[] t = byYear.getOrDefault(y, new long[4]);
                    return new SavingsRateYear(
                            y, Money.ofCents(t[0]), Money.ofCents(t[1]), savingsRate(t[0], t[1]), y == today.getYear());
                })
                .toList();

        return new PeriodStatistics(
                period,
                scope,
                period.cutoff(today),
                period.contains(today.getYear()),
                months,
                periodFigure(sum[0], full[0], months),
                periodFigure(sum[1], full[1], months),
                periodFigure(sum[2], full[2], months),
                periodFigure(sum[3], full[3], months),
                savingsRate(sum[0], sum[1]),
                years,
                periodShares(ReportKind.EXPENSE, mainSums.getOrDefault(ReportKind.EXPENSE, Map.of())),
                periodShares(ReportKind.INCOME, mainSums.getOrDefault(ReportKind.INCOME, Map.of())));
    }

    /** Where a sum counts in {income, expense, fixed, variable}. */
    private static int[] totalIndexes(ReportKind kind, CostType costType) {
        if (kind == ReportKind.INCOME) {
            return new int[] {0};
        }
        if (costType == null) {
            return new int[] {1};
        }
        return new int[] {1, costType == CostType.FIXED ? 2 : 3};
    }

    /**
     * Sums per year, kind and main category in {@code [from, to)}, plus the same sums before {@code fullEnd} (the full
     * months). Package-private for the benchmark.
     */
    ResultQuery<Record6<Integer, String, Long, String, BigDecimal, BigDecimal>> periodQuery(
            Scope scope, LocalDate from, LocalDate to, LocalDate fullEnd) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Field<Integer> year = DSL.year(BOOKING.BOOKING_DATE);
        return dsl.select(
                        year,
                        BOOKING.KIND,
                        m.ID,
                        m.COST_TYPE,
                        DSL.sum(cents()),
                        DSL.sum(cents()).filterWhere(BOOKING.BOOKING_DATE.lt(fullEnd)))
                .from(joined(c, m))
                .where(ReportFilter.base(null, scope, from, to, c))
                .groupBy(year, BOOKING.KIND, m.ID, m.COST_TYPE);
    }

    private static PeriodStatistics.Figure periodFigure(long sum, long fullSum, int months) {
        Money average = months == 0 ? null : Money.ofCents(Percent.average(fullSum, months));
        return new PeriodStatistics.Figure(
                Money.ofCents(sum), average, average == null ? null : Money.ofCents(average.cents() * 12));
    }

    /** Shares of the main categories as {@link #shares} does for a year, from the period's sums. */
    private Shares periodShares(ReportKind kind, Map<Long, Long> sums) {
        Sums asYear = new Sums();
        List<CategoryRow> tree = categories(kind);
        Map<Long, CategoryRow> byId = new HashMap<>();
        tree.forEach(row -> byId.put(row.id(), row));
        sums.forEach((main, amount) -> {
            asYear.mains.computeIfAbsent(main, k -> new Pair()).current[YEAR] = amount;
            asYear.total.current[YEAR] += amount;
            CostType costType = CostType.ofDb(byId.get(main).costType());
            if (costType != null) {
                asYear.costTypes.computeIfAbsent(costType, k -> new Pair()).current[YEAR] += amount;
            }
        });
        return shares(kind, asYear, tree);
    }

    // --- savings rate per year -------------------------------------------------------------------------------------

    /** Every year with income or expenses up to today, newest first. */
    public List<SavingsRateYear> savingsRates(Scope scope) {
        LocalDate today = today();
        return yearTotals(scope, null, today.plusDays(1)).entrySet().stream()
                .sorted(Map.Entry.<Integer, Totals>comparingByKey().reversed())
                .map(e -> new SavingsRateYear(
                        e.getKey(),
                        Money.ofCents(e.getValue().income),
                        Money.ofCents(e.getValue().expense),
                        savingsRate(e.getValue().income, e.getValue().expense),
                        e.getKey() == today.getYear()))
                .toList();
    }

    /**
     * Income, expenses, fixed and variable per year, one query with {@code FILTER} aggregates.
     *
     * @param from first day, or {@code null} for all years
     * @param to first day that no longer counts (the day after today at the latest)
     */
    private Map<Integer, Totals> yearTotals(Scope scope, LocalDate from, LocalDate to) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Field<Integer> year = DSL.year(BOOKING.BOOKING_DATE);
        Field<Long> cents = cents();
        Condition expense = BOOKING.KIND.eq(ReportKind.EXPENSE.dbValue());
        Map<Integer, Totals> totals = new TreeMap<>();
        dsl.select(
                        year,
                        DSL.sum(cents).filterWhere(BOOKING.KIND.eq(ReportKind.INCOME.dbValue())),
                        DSL.sum(cents).filterWhere(expense),
                        DSL.sum(cents).filterWhere(expense.and(m.COST_TYPE.eq(CostType.FIXED.dbValue()))),
                        DSL.sum(cents).filterWhere(expense.and(m.COST_TYPE.eq(CostType.VARIABLE.dbValue()))))
                .from(joined(c, m))
                .where(ReportFilter.base(null, scope, from, to, c))
                .groupBy(year)
                .forEach(r -> totals.put(
                        r.value1(),
                        new Totals(cents(r.value2()), cents(r.value3()), cents(r.value4()), cents(r.value5()))));
        return totals;
    }

    /**
     * The date of the scope's first income or expense booking up to today, or {@code null}. Ordered with a limit
     * rather than {@code min()}, so the database can walk the date index and stop at the first match.
     */
    private LocalDate firstBooking(Scope scope, LocalDate today) {
        Category c = CATEGORY.as("c");
        return dsl.select(BOOKING.BOOKING_DATE)
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .where(ReportFilter.base(null, scope, null, today.plusDays(1), c))
                .orderBy(BOOKING.BOOKING_DATE)
                .limit(1)
                .fetchOne(Record1::value1);
    }

    // --- trend -----------------------------------------------------------------------------------------------------

    /**
     * Monthly sums with the moving 12-month average, from the start of the range (never before the scope's first
     * booking) to the current month.
     *
     * @param categoryId a main or subcategory of the kind, or {@code null} for all
     * @throws InvalidStatisticsRequest for an unknown category or one of the other kind
     */
    public TrendStatistics trend(ReportKind kind, Scope scope, Long categoryId, TrendRange range) {
        Category c = CATEGORY.as("c");
        Condition category = DSL.noCondition();
        if (categoryId != null) {
            var row = dsl.select(CATEGORY.KIND, CATEGORY.PARENT_ID)
                    .from(CATEGORY)
                    .where(CATEGORY.ID.eq(categoryId))
                    .fetchOne();
            if (row == null || !kind.dbValue().equals(row.value1())) {
                throw new InvalidStatisticsRequest("Diese Kategorie gibt es bei den "
                        + (kind == ReportKind.EXPENSE ? "Ausgaben" : "Einnahmen") + " nicht.");
            }
            // a main category: its own bookings and its subcategories' (the matrix's main = coalesce(parent, id))
            category = row.value2() == null ? DSL.coalesce(c.PARENT_ID, c.ID).eq(categoryId) : c.ID.eq(categoryId);
        }

        LocalDate today = today();
        LocalDate first = firstBooking(scope, today);
        if (first == null) {
            return new TrendStatistics(
                    kind,
                    scope,
                    categoryId,
                    range,
                    today,
                    List.of(),
                    new TrendStatistics.Summary(0, null, null, null),
                    List.of());
        }
        int seriesStart = index(first);
        int end = index(today);
        int rangeStart = Math.max(seriesStart, range == TrendRange.ALL ? seriesStart : end - range.months() + 1);
        // the window needs the 11 months before the range, nothing earlier
        int windowStart = Math.max(seriesStart, rangeStart - 11);
        LocalDate from = LocalDate.of(windowStart / 12, windowStart % 12 + 1, 1);

        List<TrendStatistics.Month> months = new ArrayList<>();
        trendQuery(
                        ReportFilter.base(kind, scope, from, today.plusDays(1), c)
                                .and(category),
                        c,
                        windowStart,
                        end,
                        rangeStart)
                .forEach(r -> {
                    int idx = r.value1();
                    boolean running = idx == end;
                    Money moving = idx - seriesStart >= 11 && !running
                            ? Money.ofCents(
                                    r.value3().setScale(0, RoundingMode.HALF_UP).longValueExact())
                            : null;
                    months.add(new TrendStatistics.Month(
                            idx / 12, idx % 12 + 1, Money.ofCents(r.value2().longValueExact()), moving, running));
                });

        List<TrendStatistics.Month> full =
                months.stream().filter(mo -> !mo.current()).toList();
        TrendStatistics.Summary summary = new TrendStatistics.Summary(
                full.size(),
                full.isEmpty()
                        ? null
                        : Money.ofCents(Percent.average(
                                full.stream().mapToLong(mo -> mo.sum().cents()).sum(), full.size())),
                full.stream()
                        .max(Comparator.comparing(TrendStatistics.Month::sum))
                        .orElse(null),
                full.stream()
                        .min(Comparator.comparing(TrendStatistics.Month::sum))
                        .orElse(null));

        Map<Integer, Long> yearSums = new TreeMap<>(Comparator.reverseOrder());
        for (TrendStatistics.Month mo : months) {
            if (Math.max(mo.year() * 12, seriesStart) >= rangeStart) {
                yearSums.merge(mo.year(), mo.sum().cents(), Long::sum);
            }
        }
        List<TrendStatistics.YearSum> years = yearSums.entrySet().stream()
                .map(e -> new TrendStatistics.YearSum(
                        e.getKey(), Money.ofCents(e.getValue()), e.getKey() == today.getYear()))
                .toList();
        return new TrendStatistics(kind, scope, categoryId, range, today, months, summary, years);
    }

    /**
     * Monthly sums over a gap-free series of months (index = year × 12 + month − 1) with {@code AVG(...) OVER (ORDER BY
     * month ROWS BETWEEN 11 PRECEDING AND CURRENT ROW)}. The range is cut in the outer query, so the window still sees
     * the months before it. No join to the main category: a trend filters by {@code coalesce(parent, id)} directly.
     * Package-private for the benchmark.
     */
    ResultQuery<Record3<Integer, BigDecimal, BigDecimal>> trendQuery(
            Condition where, Category c, int seriesStart, int end, int rangeStart) {
        Field<Integer> idx = DSL.year(BOOKING.BOOKING_DATE)
                .mul(DSL.inline(12))
                .plus(DSL.month(BOOKING.BOOKING_DATE))
                .minus(DSL.inline(1));
        Table<?> sums = dsl.select(idx.as("idx"), DSL.sum(cents()).as("cents"))
                .from(BOOKING.join(ACCOUNT)
                        .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                        .join(c)
                        .on(c.ID.eq(BOOKING.CATEGORY_ID)))
                .where(where)
                .groupBy(idx)
                .asTable("s");
        Table<?> series = DSL.generateSeries(seriesStart, end).as("g", "idx");
        Field<Integer> month = series.field("idx", Integer.class);
        Field<BigDecimal> sum = DSL.coalesce(sums.field("cents", BigDecimal.class), DSL.inline(BigDecimal.ZERO));
        Table<?> window = dsl.select(
                        month.as("idx"),
                        sum.as("cents"),
                        DSL.avg(sum)
                                .over(DSL.orderBy(month)
                                        .rowsBetweenPreceding(11)
                                        .andCurrentRow())
                                .as("moving"))
                .from(series)
                .leftJoin(sums)
                .on(sums.field("idx", Integer.class).eq(month))
                .asTable("t");
        Field<Integer> tIdx = window.field("idx", Integer.class);
        return dsl.select(tIdx, window.field("cents", BigDecimal.class), window.field("moving", BigDecimal.class))
                .from(window)
                .where(tIdx.ge(rangeStart))
                .orderBy(tIdx);
    }

    private static int index(LocalDate date) {
        return date.getYear() * 12 + date.getMonthValue() - 1;
    }

    // --- shared ----------------------------------------------------------------------------------------------------

    /** Booking, account, the booked-on category {@code c} and its main category {@code m} (as the matrix). */
    private static TableOnConditionStep<?> joined(Category c, Category m) {
        return BOOKING.join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .join(m)
                .on(m.ID.eq(DSL.coalesce(c.PARENT_ID, c.ID)));
    }

    /** The raw bigint: the Money converter doesn't apply to aggregates. */
    private static Field<Long> cents() {
        return DSL.field(BOOKING.AMOUNT.getQualifiedName(), Long.class);
    }

    private static long cents(BigDecimal sum) {
        return sum == null ? 0 : sum.longValueExact();
    }

    /** Main and subcategories of a kind, mains sorted by name, subs by name. */
    private List<CategoryRow> categories(ReportKind kind) {
        return dsl
                .select(CATEGORY.ID, CATEGORY.NAME, CATEGORY.PARENT_ID, CATEGORY.COST_TYPE, CATEGORY.ARCHIVED)
                .from(CATEGORY)
                .where(CATEGORY.KIND.eq(kind.dbValue()))
                .fetch(r -> new CategoryRow(r.value1(), r.value2(), r.value3(), r.value4(), r.value5()))
                .stream()
                .sorted(Comparator.comparing(CategoryRow::name, GERMAN))
                .toList();
    }

    private record CategoryRow(long id, String name, Long parentId, String costType, boolean archived) {}

    private record Totals(long income, long expense, long fixed, long variable) {
        static final Totals NONE = new Totals(0, 0, 0, 0);
    }

    /** Sums of Y and Y−1; each long[13] holds 12 months and the year. */
    private static final class Pair {
        final long[] current = new long[13];
        final long[] previous = new long[13];

        Change change() {
            return new Change(Money.ofCents(current[YEAR]), Money.ofCents(previous[YEAR]));
        }
    }

    private static final class Sums {
        final Map<Long, Pair> categories = new HashMap<>();
        final Map<Long, Pair> mains = new HashMap<>();
        final Map<CostType, Pair> costTypes = new HashMap<>();
        final Pair total = new Pair();
    }
}
