package financeflow.reporting;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.schema.tables.Category;
import financeflow.planning.WishlistService;
import financeflow.planning.domain.PlannedWishlist;
import financeflow.reporting.YearReport.Group;
import financeflow.reporting.YearReport.MainCategory;
import financeflow.reporting.YearReport.Planned;
import financeflow.reporting.YearReport.PlannedItem;
import financeflow.reporting.YearReport.Row;
import java.math.BigDecimal;
import java.text.Collator;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record9;
import org.jooq.ResultQuery;
import org.jooq.impl.DSL;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queries behind the income and expenses views (FR-IE-1 to FR-IE-5), CQRS-lite (ADR-0005): SQL on ledger's tables,
 * straight into view models.
 *
 * <ul>
 *   <li>Only {@code income} / {@code expense} bookings count; transfers and corrections never do (FR-IE-5).
 *   <li>Private and business are separated by the account's scope (FR-ACC-5, Q14).
 *   <li>All sums come from one query with {@code GROUP BY ROLLUP(cost type, main, category), ROLLUP(month)}: every
 *       cell, subtotal and total in one round trip, computed by the database from the same rows.
 *   <li>The drill-down uses the same filters, so a cell's bookings always add up to the cell (FR-IE-4).
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class IncomeExpenseReport {

    private static final Collator GERMAN = Collator.getInstance(Locale.GERMAN);
    private static final int YEAR = 12; // index of the year column in the long[13] sums

    /** Label of the planned wishlist row (WP-48). */
    public static final String PLANNED_LABEL = "Wunschliste (geplant)";

    private final DSLContext dsl;
    private final WishlistService wishlist;
    private final Clock clock;

    IncomeExpenseReport(DSLContext dsl, WishlistService wishlist, ObjectProvider<Clock> clock) {
        this.dsl = dsl;
        this.wishlist = wishlist;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    /** Today in {@code Europe/Berlin}: the last day a period counts. */
    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), StatisticsReport.BERLIN);
    }

    /** Every year with income or expenses in this scope, newest first (FR-IE-3). */
    public List<Integer> years(Scope scope) {
        Field<Integer> year = DSL.year(BOOKING.BOOKING_DATE);
        return dsl.selectDistinct(year)
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .where(BOOKING.KIND.in("income", "expense"))
                .and(ACCOUNT.SCOPE.eq(scope.dbValue()))
                .orderBy(year.desc())
                .fetch(year);
    }

    /** The year matrix of bookings only (no planned wishlist line). */
    public YearReport year(ReportKind kind, Scope scope, int year) {
        return year(kind, scope, year, false);
    }

    /**
     * The year matrix. Shows every active category of the kind (empty rows included, so the layout is stable) and
     * archived ones only if they have bookings that year.
     *
     * <p>With {@code includePlanned}, the expenses of the current year in the private scope get the planned wishlist
     * line (WP-48) from {@code planning}'s public API: one row "Wunschliste (geplant)" as the last row of the chosen
     * category's main category, valued in the current month only, and counted into that main category, its cost type
     * and the totals. Only when a category is chosen and the sum is positive. Nothing else (drill-down, other years,
     * the business scope, income) ever sees it.
     */
    public YearReport year(ReportKind kind, Scope scope, int year, boolean includePlanned) {
        Sums sums = sums(kind, scope, year);
        List<CategoryRow> tree = categoryRows(kind);
        Planned planned =
                includePlanned && kind == ReportKind.EXPENSE && scope == Scope.PRIVATE ? planned(tree, year) : null;
        if (planned != null) {
            sums.addPlanned(planned);
        }

        Map<Long, List<CategoryRow>> subsByMain = new HashMap<>();
        tree.stream()
                .filter(c -> c.parentId() != null)
                .forEach(c -> subsByMain
                        .computeIfAbsent(c.parentId(), k -> new ArrayList<>())
                        .add(c));

        Map<CostType, List<MainCategory>> mainsByCostType = new HashMap<>();
        tree.stream()
                .filter(c -> c.parentId() == null)
                .sorted(Comparator.comparing(CategoryRow::name, GERMAN))
                .forEach(main -> {
                    List<CategoryRow> subs = subsByMain.getOrDefault(main.id(), List.of());
                    List<Row> rows = new ArrayList<>();
                    // "(ohne Unterkategorie)": always for a main without subcategories, else only if used that year
                    if (subs.isEmpty() || sums.hasCategory(main.id())) {
                        rows.add(new Row(main.id(), null, main.archived(), sums.category(main.id())));
                    }
                    subs.stream()
                            .sorted(Comparator.comparing(CategoryRow::name, GERMAN))
                            .filter(sub -> visible(sub.archived() || main.archived(), sums.hasCategory(sub.id())))
                            .forEach(sub -> rows.add(new Row(
                                    sub.id(), sub.name(), sub.archived() || main.archived(), sums.category(sub.id()))));
                    if (planned != null && planned.mainCategoryId() == main.id()) {
                        rows.add(plannedRow(planned));
                    }
                    if (visible(main.archived(), sums.hasMain(main.id()))) {
                        mainsByCostType
                                .computeIfAbsent(CostType.ofDb(main.costType()), k -> new ArrayList<>())
                                .add(new MainCategory(
                                        main.id(), main.name(), main.archived(), rows, sums.main(main.id())));
                    }
                });

        List<Group> groups = new ArrayList<>();
        if (kind == ReportKind.INCOME) {
            groups.add(new Group(null, mainsByCostType.getOrDefault(null, List.of()), sums.total()));
        } else {
            for (CostType costType : CostType.values()) {
                List<MainCategory> mains = mainsByCostType.getOrDefault(costType, List.of());
                if (!mains.isEmpty()) {
                    groups.add(new Group(costType, mains, sums.costType(costType)));
                }
            }
        }
        return new YearReport(year, kind, scope, groups, sums.total(), planned);
    }

    /** The planned wishlist line for this year, or {@code null} if it doesn't show (WP-48). */
    private Planned planned(List<CategoryRow> tree, int year) {
        PlannedWishlist plan = wishlist.plannedExpense();
        if (!plan.shows() || plan.month().getYear() != year) {
            return null;
        }
        CategoryRow category = tree.stream()
                .filter(c -> c.id() == plan.categoryId())
                .findFirst()
                .orElse(null);
        if (category == null) {
            return null; // not an expense category: the settings check prevents that
        }
        CategoryRow main = category.parentId() == null
                ? category
                : tree.stream()
                        .filter(c -> c.id() == category.parentId())
                        .findFirst()
                        .orElseThrow();
        return new Planned(
                category.id(),
                main.id(),
                CostType.ofDb(main.costType()),
                plan.month().getMonthValue(),
                plan.total(),
                plan.items().stream()
                        .map(i -> new PlannedItem(i.id(), i.name(), i.countedPrice()))
                        .toList());
    }

    private static Row plannedRow(Planned planned) {
        long[] cents = new long[13];
        cents[planned.month() - 1] = planned.amount().cents();
        cents[YEAR] = planned.amount().cents();
        return new Row(planned.categoryId(), PLANNED_LABEL, false, Amounts.of(cents), true);
    }

    /** The bookings behind one cell, oldest first (FR-IE-4). */
    public List<BookingLine> cell(Cell cell) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Condition where = ReportFilter.period(cell.kind(), cell.scope(), cell.year(), cell.month(), cell.until(), c);
        return lines(where, cell.costType(), cell.mainCategoryId(), cell.categoryId(), c, m);
    }

    /** The bookings behind one value of a period (WP-54), oldest first, up to today. */
    public List<BookingLine> periodCell(PeriodCell cell) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Period period = cell.period();
        LocalDate from = cell.year() == null ? period.firstDay() : LocalDate.of(cell.year(), 1, 1);
        LocalDate to = cell.year() == null ? period.end() : LocalDate.of(cell.year() + 1, 1, 1);
        Condition where = ReportFilter.base(cell.kind(), cell.scope(), from, ReportFilter.earlier(to, today()), c);
        return lines(where, cell.costType(), cell.mainCategoryId(), cell.categoryId(), c, m);
    }

    private List<BookingLine> lines(
            Condition where, CostType costType, Long mainCategoryId, Long categoryId, Category c, Category m) {
        if (costType != null) {
            where = where.and(m.COST_TYPE.eq(costType.dbValue()));
        }
        if (mainCategoryId != null) {
            where = where.and(m.ID.eq(mainCategoryId));
        }
        if (categoryId != null) {
            where = where.and(c.ID.eq(categoryId));
        }
        return dsl.select(
                        BOOKING.ID,
                        BOOKING.BOOKING_DATE,
                        BOOKING.AMOUNT,
                        BOOKING.ACCOUNT_ID,
                        ACCOUNT.NAME,
                        BOOKING.CATEGORY_ID,
                        m.NAME,
                        DSL.when(c.PARENT_ID.isNotNull(), c.NAME),
                        BOOKING.NOTE,
                        BOOKING.DESCRIPTION)
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .join(m)
                .on(m.ID.eq(DSL.coalesce(c.PARENT_ID, c.ID)))
                .where(where)
                .orderBy(BOOKING.BOOKING_DATE, BOOKING.ID)
                .fetch(r -> new BookingLine(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        r.value4(),
                        r.value5(),
                        r.value6(),
                        r.value7(),
                        r.value8(),
                        r.value9(),
                        r.value10()));
    }

    // --- a period (WP-54) ------------------------------------------------------------------------------------------

    /**
     * Category × year of a period, up to today. The same tree as {@link #year}: every active category of the kind
     * (empty rows included), archived ones only with bookings in the period; never the planned wishlist line.
     */
    public PeriodReport period(ReportKind kind, Scope scope, Period period) {
        LocalDate today = today();
        int columns = period.length();
        int sumIndex = columns;
        Map<Long, long[]> categories = new HashMap<>();
        Map<Long, long[]> mains = new HashMap<>();
        Map<CostType, long[]> costTypes = new HashMap<>();
        long[] total = new long[columns + 1];
        periodQuery(kind, scope, period, today).forEach(r -> {
            if (r.value5() == null) {
                return; // the grand-total grouping set of an empty result
            }
            long[] target;
            if (r.value8() == 0) {
                target = categories.computeIfAbsent(r.value3(), k -> new long[columns + 1]);
            } else if (r.value7() == 0) {
                target = mains.computeIfAbsent(r.value2(), k -> new long[columns + 1]);
            } else if (r.value6() == 0) {
                target = costTypes.computeIfAbsent(CostType.ofDb(r.value1()), k -> new long[columns + 1]);
            } else {
                target = total;
            }
            target[r.value9() == 1 ? sumIndex : r.value4() - period.from()] =
                    r.value5().longValueExact();
        });
        long[] zero = new long[columns + 1];

        List<CategoryRow> tree = categoryRows(kind);
        Map<Long, List<CategoryRow>> subsByMain = new HashMap<>();
        tree.stream()
                .filter(c -> c.parentId() != null)
                .forEach(c -> subsByMain
                        .computeIfAbsent(c.parentId(), k -> new ArrayList<>())
                        .add(c));
        Map<CostType, List<PeriodReport.MainCategory>> mainsByCostType = new HashMap<>();
        tree.stream()
                .filter(c -> c.parentId() == null)
                .sorted(Comparator.comparing(CategoryRow::name, GERMAN))
                .forEach(main -> {
                    List<CategoryRow> subs = subsByMain.getOrDefault(main.id(), List.of());
                    List<PeriodReport.Row> rows = new ArrayList<>();
                    if (subs.isEmpty() || categories.containsKey(main.id())) {
                        rows.add(new PeriodReport.Row(
                                main.id(),
                                null,
                                main.archived(),
                                PeriodReport.YearAmounts.of(categories.getOrDefault(main.id(), zero))));
                    }
                    subs.stream()
                            .sorted(Comparator.comparing(CategoryRow::name, GERMAN))
                            .filter(sub -> visible(sub.archived() || main.archived(), categories.containsKey(sub.id())))
                            .forEach(sub -> rows.add(new PeriodReport.Row(
                                    sub.id(),
                                    sub.name(),
                                    sub.archived() || main.archived(),
                                    PeriodReport.YearAmounts.of(categories.getOrDefault(sub.id(), zero)))));
                    if (visible(main.archived(), mains.containsKey(main.id()))) {
                        mainsByCostType
                                .computeIfAbsent(CostType.ofDb(main.costType()), k -> new ArrayList<>())
                                .add(new PeriodReport.MainCategory(
                                        main.id(),
                                        main.name(),
                                        main.archived(),
                                        rows,
                                        PeriodReport.YearAmounts.of(mains.getOrDefault(main.id(), zero))));
                    }
                });

        List<PeriodReport.Group> groups = new ArrayList<>();
        if (kind == ReportKind.INCOME) {
            groups.add(new PeriodReport.Group(
                    null, mainsByCostType.getOrDefault(null, List.of()), PeriodReport.YearAmounts.of(total)));
        } else {
            for (CostType costType : CostType.values()) {
                List<PeriodReport.MainCategory> ms = mainsByCostType.getOrDefault(costType, List.of());
                if (!ms.isEmpty()) {
                    groups.add(new PeriodReport.Group(
                            costType, ms, PeriodReport.YearAmounts.of(costTypes.getOrDefault(costType, zero))));
                }
            }
        }
        return new PeriodReport(
                period,
                kind,
                scope,
                period.cutoff(today),
                period.years().boxed().toList(),
                groups,
                PeriodReport.YearAmounts.of(total));
    }

    /**
     * Like {@link #sumsQuery} with the year in place of the month: {@code ROLLUP(cost type, main, category),
     * ROLLUP(year)} over the period up to today. Package-private for the benchmark.
     */
    ResultQuery<Record9<String, Long, Long, Integer, BigDecimal, Integer, Integer, Integer, Integer>> periodQuery(
            ReportKind kind, Scope scope, Period period, LocalDate today) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Field<Integer> year = DSL.year(BOOKING.BOOKING_DATE);
        Field<Long> cents = DSL.field(BOOKING.AMOUNT.getQualifiedName(), Long.class);
        return dsl.select(
                        m.COST_TYPE,
                        m.ID,
                        c.ID,
                        year,
                        DSL.sum(cents),
                        DSL.grouping(m.COST_TYPE),
                        DSL.grouping(m.ID),
                        DSL.grouping(c.ID),
                        DSL.grouping(year))
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .join(m)
                .on(m.ID.eq(DSL.coalesce(c.PARENT_ID, c.ID)))
                .where(ReportFilter.base(kind, scope, period.firstDay(), ReportFilter.earlier(period.end(), today), c))
                .groupBy(DSL.rollup(m.COST_TYPE, m.ID, c.ID), DSL.rollup(year));
    }

    private List<CategoryRow> categoryRows(ReportKind kind) {
        return dsl.select(CATEGORY.ID, CATEGORY.NAME, CATEGORY.PARENT_ID, CATEGORY.COST_TYPE, CATEGORY.ARCHIVED)
                .from(CATEGORY)
                .where(CATEGORY.KIND.eq(kind.dbValue()))
                .fetch(r -> new CategoryRow(r.value1(), r.value2(), r.value3(), r.value4(), r.value5()));
    }

    // --- the aggregate ---------------------------------------------------------------------------------------------

    /**
     * One row per (level, month): {@code GROUPING(x) = 1} marks "all x". ROLLUP over the hierarchy times ROLLUP over
     * the month yields rows, main subtotals, cost-type subtotals and the total, each per month and for the year.
     * Package-private for the benchmark ({@code EXPLAIN ANALYZE}).
     */
    ResultQuery<Record9<String, Long, Long, Integer, BigDecimal, Integer, Integer, Integer, Integer>> sumsQuery(
            ReportKind kind, Scope scope, int year) {
        Category c = CATEGORY.as("c");
        Category m = CATEGORY.as("m");
        Field<Integer> month = DSL.month(BOOKING.BOOKING_DATE);
        // SUM over the raw bigint (the Money converter doesn't apply to aggregates)
        Field<Long> cents = DSL.field(BOOKING.AMOUNT.getQualifiedName(), Long.class);
        return dsl.select(
                        m.COST_TYPE,
                        m.ID,
                        c.ID,
                        month,
                        DSL.sum(cents),
                        DSL.grouping(m.COST_TYPE),
                        DSL.grouping(m.ID),
                        DSL.grouping(c.ID),
                        DSL.grouping(month))
                .from(BOOKING)
                .join(ACCOUNT)
                .on(ACCOUNT.ID.eq(BOOKING.ACCOUNT_ID))
                .join(c)
                .on(c.ID.eq(BOOKING.CATEGORY_ID))
                .join(m)
                .on(m.ID.eq(DSL.coalesce(c.PARENT_ID, c.ID)))
                .where(ReportFilter.period(kind, scope, year, null, null, c))
                .groupBy(DSL.rollup(m.COST_TYPE, m.ID, c.ID), DSL.rollup(month));
    }

    private Sums sums(ReportKind kind, Scope scope, int year) {
        Sums sums = new Sums();
        sumsQuery(kind, scope, year).forEach(r -> {
            if (r.value5() == null) {
                return; // no bookings at all: the grand-total grouping set () still yields one row, with SUM = NULL
            }
            // ROLLUP(cost type, main, category) only yields these four levels; the month is an independent ROLLUP
            long[] target;
            if (r.value8() == 0) {
                target = sums.categories.computeIfAbsent(r.value3(), k -> new long[13]);
            } else if (r.value7() == 0) {
                target = sums.mains.computeIfAbsent(r.value2(), k -> new long[13]);
            } else if (r.value6() == 0) {
                target = sums.costTypes.computeIfAbsent(CostType.ofDb(r.value1()), k -> new long[13]);
            } else {
                target = sums.total;
            }
            target[r.value9() == 1 ? YEAR : r.value4() - 1] = r.value5().longValueExact();
        });
        return sums;
    }

    /** Archived categories only appear in years where they were used (ADR-0004 rule 12). */
    private static boolean visible(boolean archived, boolean hasBookings) {
        return !archived || hasBookings;
    }

    private record CategoryRow(long id, String name, Long parentId, String costType, boolean archived) {}

    /** Sums per level; each long[13] holds 12 months and the year. */
    private static final class Sums {
        final Map<Long, long[]> categories = new HashMap<>();
        final Map<Long, long[]> mains = new HashMap<>();
        final Map<CostType, long[]> costTypes = new HashMap<>();
        final long[] total = new long[13];

        boolean hasCategory(long id) {
            return categories.containsKey(id);
        }

        boolean hasMain(long id) {
            return mains.containsKey(id);
        }

        Amounts category(long id) {
            return amounts(categories.get(id));
        }

        Amounts main(long id) {
            return amounts(mains.get(id));
        }

        Amounts costType(CostType costType) {
            return amounts(costTypes.get(costType));
        }

        Amounts total() {
            return Amounts.of(total);
        }

        /** The planned line counts into its main category, cost type and the totals, in its month and the year. */
        void addPlanned(Planned planned) {
            long cents = planned.amount().cents();
            for (long[] target : List.of(
                    mains.computeIfAbsent(planned.mainCategoryId(), k -> new long[13]),
                    costTypes.computeIfAbsent(planned.costType(), k -> new long[13]),
                    total)) {
                target[planned.month() - 1] = Math.addExact(target[planned.month() - 1], cents);
                target[YEAR] = Math.addExact(target[YEAR], cents);
            }
        }

        private static Amounts amounts(long[] cents) {
            return cents == null ? Amounts.ZERO : Amounts.of(cents);
        }
    }
}
