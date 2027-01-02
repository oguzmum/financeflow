package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.PostgresTestConfiguration;
import financeflow.reporting.YearReport.Group;
import financeflow.reporting.YearReport.MainCategory;
import financeflow.reporting.YearReport.Row;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The income/expenses queries (WP-25) against a real PostgreSQL and the real schema (ADR-0005: coupled to it). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class IncomeExpenseReportIT {

    private static final ReportKind EXPENSE = ReportKind.EXPENSE;
    private static final ReportKind INCOME = ReportKind.INCOME;
    private static final Scope PRIVATE = Scope.PRIVATE;
    private static final Scope BUSINESS = Scope.BUSINESS;

    @Autowired
    private IncomeExpenseReport report;

    @Autowired
    private DSLContext dsl;

    private void truncate() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
    }

    /** A small year, computed by hand. */
    @Nested
    class HandChecked {

        long giro, bar, firma;
        long wohnen, miete, strom, essen, cafe, freizeit, alt, altkram;
        long gehalt, nebenjob, plattform;

        @BeforeEach
        void seed() {
            truncate();
            giro = account("Giro", "private");
            bar = account("Bar", "private");
            firma = account("Firma", "business");

            wohnen = category("Wohnen", "expense", null, "fixed", false);
            miete = category("Miete", "expense", wohnen, null, false);
            strom = category("Strom", "expense", wohnen, null, false);
            essen = category("Essen", "variable");
            cafe = category("Café", "expense", essen, null, false);
            freizeit = category("Freizeit", "variable");
            alt = category("Alt", "expense", null, "variable", true);
            altkram = category("Altkram", "expense", alt, null, true);
            gehalt = category("Gehalt", "income", null, null, false);
            nebenjob = category("Nebenjob", "income", null, null, false);
            plattform = category("Plattform", "income", nebenjob, null, false);

            expense("2025-01-01", 80_000, giro, miete);
            expense("2025-02-01", 80_000, giro, miete);
            expense("2025-01-15", 6_000, giro, strom);
            expense("2025-01-20", 380, bar, cafe); // two identical coffees
            expense("2025-01-20", 380, bar, cafe);
            expense("2025-03-31", 420, bar, cafe);
            expense("2025-02-10", 1_000, giro, essen); // on the main category itself
            expense("2025-12-31", 2_000, giro, freizeit);
            expense("2025-01-01", 50_000, firma, miete); // business
            expense("2024-12-31", 75_000, giro, miete); // other years
            expense("2026-01-01", 80_000, giro, miete);
            expense("2024-06-01", 999, giro, altkram); // archived, used in 2024 only
            transfer("2025-01-05", 5_000, giro, bar); // never income or expense (FR-IE-5)
            correction("2025-01-31", 100, bar, "decrease");
            correction("2025-01-31", 100_000, giro, "increase");

            income("2025-01-28", 250_000, giro, gehalt);
            income("2025-02-28", 250_000, giro, gehalt);
            income("2025-02-15", 1_999, firma, plattform);
        }

        @Test
        void expensesHaveRowsMainAndCostTypeSubtotalsAndTotals() {
            YearReport y = report.year(EXPENSE, PRIVATE, 2025);

            assertThat(y.groups()).extracting(Group::costType).containsExactly(CostType.FIXED, CostType.VARIABLE);
            Group fixed = y.groups().get(0);
            MainCategory w = fixed.mains().getFirst();
            assertThat(w.name()).isEqualTo("Wohnen");
            assertThat(w.rows()).extracting(Row::name).containsExactly("Miete", "Strom"); // no "(ohne)" row: unused
            assertAmounts(w.rows().get(0).amounts(), 1_600_00, 1, 800_00, 2, 800_00);
            assertAmounts(w.subtotal(), 1_660_00, 1, 860_00, 2, 800_00);
            assertAmounts(fixed.subtotal(), 1_660_00, 1, 860_00, 2, 800_00);

            Group variable = y.groups().get(1);
            assertThat(variable.mains()).extracting(MainCategory::name).containsExactly("Essen", "Freizeit");
            MainCategory e = variable.mains().get(0);
            assertThat(e.rows()).extracting(Row::name).containsExactly(null, "Café");
            assertAmounts(e.rows().get(0).amounts(), 10_00, 2, 10_00);
            assertAmounts(e.rows().get(1).amounts(), 11_80, 1, 7_60, 3, 4_20);
            assertAmounts(e.subtotal(), 21_80, 1, 7_60, 2, 10_00, 3, 4_20);
            // a main without subcategories has only its own row
            assertThat(variable.mains().get(1).rows()).singleElement().satisfies(r -> {
                assertThat(r.isMainItself()).isTrue();
                assertAmounts(r.amounts(), 20_00, 12, 20_00);
            });
            assertAmounts(variable.subtotal(), 41_80);

            assertAmounts(y.total(), 1_701_80, 1, 867_60, 2, 810_00, 3, 4_20, 12, 20_00);
        }

        @Test
        void businessIsSeparateFromPrivate() {
            YearReport business = report.year(EXPENSE, BUSINESS, 2025);

            assertAmounts(business.total(), 500_00, 1, 500_00);
            assertThat(report.year(INCOME, BUSINESS, 2025).total().year()).isEqualTo(Money.ofCents(19_99));
            assertThat(report.year(INCOME, PRIVATE, 2025).total().year()).isEqualTo(Money.ofCents(5_000_00));
        }

        @Test
        void incomeHasOneGroupAndShowsEmptyActiveCategories() {
            YearReport y = report.year(INCOME, PRIVATE, 2025);

            assertThat(y.groups()).singleElement().satisfies(g -> {
                assertThat(g.costType()).isNull();
                assertThat(g.mains()).extracting(MainCategory::name).containsExactly("Gehalt", "Nebenjob");
                assertThat(g.mains().get(1).rows()).extracting(Row::name).containsExactly("Plattform");
                assertThat(g.mains().get(1).subtotal()).isEqualTo(Amounts.ZERO);
            });
        }

        @Test
        void archivedCategoriesOnlyShowInYearsTheyWereUsed() {
            assertThat(mainNames(report.year(EXPENSE, PRIVATE, 2025))).doesNotContain("Alt");

            YearReport y2024 = report.year(EXPENSE, PRIVATE, 2024);
            assertThat(mainNames(y2024)).contains("Alt");
            MainCategory alt = y2024.groups().stream()
                    .flatMap(g -> g.mains().stream())
                    .filter(m -> m.name().equals("Alt"))
                    .findFirst()
                    .orElseThrow();
            assertThat(alt.archived()).isTrue();
            assertThat(alt.rows()).extracting(Row::name).containsExactly("Altkram");
        }

        @Test
        void yearWithoutBookingsIsAllZero() {
            YearReport y = report.year(EXPENSE, BUSINESS, 2019);

            assertThat(y.total()).isEqualTo(Amounts.ZERO);
            assertThat(y.groups())
                    .flatExtracting(Group::mains)
                    .extracting(MainCategory::name)
                    .contains("Wohnen", "Essen");
            assertThat(report.cell(Cell.total(EXPENSE, BUSINESS, 2019, null))).isEmpty();
        }

        @Test
        void yearPickerOffersEveryYearWithData() {
            assertThat(report.years(PRIVATE)).containsExactly(2026, 2025, 2024);
            assertThat(report.years(BUSINESS)).containsExactly(2025);
        }

        @Test
        void drillDownListsExactlyTheBookingsOfTheCell() {
            List<BookingLine> coffees = report.cell(Cell.row(EXPENSE, PRIVATE, 2025, 1, cafe));
            assertThat(coffees).hasSize(2).allSatisfy(l -> {
                assertThat(l.account()).isEqualTo("Bar");
                assertThat(l.mainCategory()).isEqualTo("Essen");
                assertThat(l.subcategory()).isEqualTo("Café");
            });

            assertThat(report.cell(Cell.row(EXPENSE, PRIVATE, 2025, null, essen)))
                    .singleElement()
                    .satisfies(l -> assertThat(l.subcategory()).isNull());
            assertThat(report.cell(Cell.main(EXPENSE, PRIVATE, 2025, null, essen)))
                    .hasSize(4);
            assertThat(report.cell(Cell.costType(EXPENSE, PRIVATE, 2025, 1, CostType.FIXED)))
                    .extracting(BookingLine::amount)
                    .containsExactly(Money.ofCents(800_00), Money.ofCents(60_00));
            assertThat(report.cell(Cell.total(EXPENSE, PRIVATE, 2025, null))).hasSize(8);
        }
    }

    /** Random data: every cell equals the sum of its drill-down, and the year total equals all bookings of the year. */
    @Nested
    class Reconciles {

        @BeforeEach
        void seed() {
            truncate();
            long giro = account("Giro", "private");
            long bar = account("Bar", "private");
            long firma = account("Firma", "business");
            List<Long> expenses = new ArrayList<>();
            List<Long> incomes = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                long main = category("Ausgabe " + i, "expense", null, i % 2 == 0 ? "fixed" : "variable", false);
                expenses.add(main);
                for (int j = 0; j < i; j++) {
                    expenses.add(category("Unter " + i + "." + j, "expense", main, null, j == 2));
                }
                long incomeMain = category("Einnahme " + i, "income", null, null, false);
                incomes.add(incomeMain);
                if (i % 2 == 1) {
                    incomes.add(category("Quelle " + i, "income", incomeMain, null, false));
                }
            }
            dsl.execute("SELECT setseed(0.42)");
            randomBookings("expense", 3_000, expenses, giro, bar, firma);
            randomBookings("income", 500, incomes, giro, bar, firma);
            dsl.execute(String.format("""
                    INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)
                    SELECT 'transfer', date '2023-01-01' + (random() * 1094)::int, 1 + (random() * 50000)::int, %d, %d
                    FROM generate_series(1, 300)""", giro, bar));
            dsl.execute(String.format("""
                    INSERT INTO booking (kind, booking_date, amount, account_id, direction)
                    SELECT 'correction', date '2023-01-01' + (random() * 1094)::int, 1 + (random() * 5000)::int, %d,
                           CASE WHEN random() < 0.5 THEN 'increase' ELSE 'decrease' END
                    FROM generate_series(1, 100)""", bar));
        }

        @Test
        void everyCellEqualsItsDrillDown() {
            int cells = 0;
            for (int year : List.of(2023, 2024, 2025)) {
                for (ReportKind kind : ReportKind.values()) {
                    for (Scope scope : Scope.values()) {
                        YearReport y = report.year(kind, scope, year);
                        assertThat(y.total().year())
                                .as("%s %s %d: year total = all bookings", kind, scope, year)
                                .isEqualTo(sumOfAll(kind, scope, year));
                        for (Integer month : months()) {
                            cells += check(y.total(), month, Cell.total(kind, scope, year, month));
                            for (Group g : y.groups()) {
                                if (g.costType() != null) {
                                    cells += check(
                                            g.subtotal(), month, Cell.costType(kind, scope, year, month, g.costType()));
                                }
                                for (MainCategory m : g.mains()) {
                                    cells += check(m.subtotal(), month, Cell.main(kind, scope, year, month, m.id()));
                                    for (Row r : m.rows()) {
                                        cells += check(
                                                r.amounts(), month, Cell.row(kind, scope, year, month, r.categoryId()));
                                    }
                                }
                            }
                        }
                    }
                }
            }
            assertThat(cells).isGreaterThan(1_000);
        }

        @Test
        void subtotalsAreSumsOfTheirParts() {
            YearReport y = report.year(EXPENSE, PRIVATE, 2024);
            for (Group g : y.groups()) {
                for (MainCategory m : g.mains()) {
                    assertThat(Money.sum(m.rows().stream()
                                    .map(r -> r.amounts().year())
                                    .toList()))
                            .isEqualTo(m.subtotal().year());
                }
                assertThat(Money.sum(
                                g.mains().stream().map(m -> m.subtotal().year()).toList()))
                        .isEqualTo(g.subtotal().year());
            }
            assertThat(Money.sum(
                            y.groups().stream().map(g -> g.subtotal().year()).toList()))
                    .isEqualTo(y.total().year());
            assertThat(Money.sum(y.total().months())).isEqualTo(y.total().year());
        }

        private int check(Amounts amounts, Integer month, Cell cell) {
            Money expected = month == null ? amounts.year() : amounts.month(month);
            Money drilled = Money.sum(
                    report.cell(cell).stream().map(BookingLine::amount).toList());
            assertThat(drilled).as(cell.toString()).isEqualTo(expected);
            return 1;
        }

        private Money sumOfAll(ReportKind kind, Scope scope, int year) {
            Object sum = dsl.fetchValue(
                    "SELECT coalesce(sum(b.amount), 0) FROM booking b JOIN account a ON a.id = b.account_id"
                            + " WHERE b.kind = ? AND a.scope = ? AND extract(year FROM b.booking_date) = ?",
                    kind.dbValue(),
                    scope.dbValue(),
                    year);
            return Money.ofCents(((Number) sum).longValue());
        }

        private static List<Integer> months() {
            List<Integer> months = new ArrayList<>();
            months.add(null);
            for (int m = 1; m <= 12; m++) {
                months.add(m);
            }
            return months;
        }

        private void randomBookings(String kind, int count, List<Long> categories, long... accounts) {
            dsl.execute(String.format(
                    """
                    INSERT INTO booking (kind, booking_date, amount, account_id, category_id)
                    SELECT '%s', date '2023-01-01' + (random() * 1094)::int, 1 + (random() * 20000)::int,
                           (ARRAY[%s])[1 + floor(random() * %d)::int], (ARRAY[%s])[1 + floor(random() * %d)::int]
                    FROM generate_series(1, %d)""",
                    kind,
                    LongStream.of(accounts).mapToObj(Long::toString).collect(Collectors.joining(",")),
                    accounts.length,
                    categories.stream().map(Object::toString).collect(Collectors.joining(",")),
                    categories.size(),
                    count));
        }
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    /** @param expected year total, then pairs of (month, cents); months not listed must be 0 */
    private static void assertAmounts(Amounts amounts, long... expected) {
        assertThat(amounts.year()).as("year").isEqualTo(Money.ofCents(expected[0]));
        if (expected.length == 1) {
            return;
        }
        long[] months = new long[12];
        for (int i = 1; i < expected.length; i += 2) {
            months[(int) expected[i] - 1] = expected[i + 1];
        }
        assertThat(amounts.months())
                .containsExactlyElementsOf(
                        LongStream.of(months).mapToObj(Money::ofCents).toList());
    }

    private static List<String> mainNames(YearReport y) {
        return y.groups().stream()
                .flatMap(g -> g.mains().stream())
                .map(MainCategory::name)
                .toList();
    }

    private long account(String name, String scope) {
        return ((Number) dsl.fetchValue(
                        "INSERT INTO account (name, kind, scope, is_top_level) VALUES (?, 'checking', ?, true)"
                                + " RETURNING id",
                        name,
                        scope))
                .longValue();
    }

    private long category(String name, String costType) {
        return category(name, "expense", null, costType, false);
    }

    private long category(String name, String kind, Long parentId, String costType, boolean archived) {
        return ((Number) dsl.fetchValue(
                        "INSERT INTO category (name, kind, parent_id, is_main, parent_is_main, cost_type, archived)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
                        name,
                        kind,
                        parentId,
                        parentId == null,
                        parentId == null ? null : Boolean.TRUE,
                        costType,
                        archived))
                .longValue();
    }

    private void expense(String date, long cents, long account, long category) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, category_id) VALUES ('expense', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                account,
                category);
    }

    private void income(String date, long cents, long account, long category) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, category_id) VALUES ('income', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                account,
                category);
    }

    private void transfer(String date, long cents, long from, long to) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)"
                        + " VALUES ('transfer', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                from,
                to);
    }

    private void correction(String date, long cents, long account, String direction) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, direction) VALUES ('correction', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                account,
                direction);
    }
}
