package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.PostgresTestConfiguration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * S-9.1 benchmark (QA-9): synthetic 10× dataset (~150k bookings over 16 years), p95 per report query, plus the query
 * plan. Not in CI (timing depends on the machine); the target is p95 < 300 ms on the reference machine (C-8).
 *
 * <pre>
 * BENCHMARK=1 ./mvnw verify -Dit.test=ReportingBenchmarkIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * <p>Writes {@code target/benchmark/reporting.txt} (timings and {@code EXPLAIN ANALYZE}). Data is fully synthetic.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@EnabledIfEnvironmentVariable(named = "BENCHMARK", matches = ".+")
class ReportingBenchmarkIT {

    private static final int RUNS = 50;
    private static final int WARMUP = 10;
    private static final long P95_LIMIT_MS = 300;
    private static final Path OUT = Path.of("target/benchmark/reporting.txt");

    @Autowired
    private IncomeExpenseReport report;

    @Autowired
    private StatisticsReport statistics;

    @Autowired
    private BalanceHistoryReport balances;

    @Autowired
    private DSLContext dsl;

    @Test
    void reportsStayFastWithTenTimesTheData() throws IOException {
        seed();
        StringBuilder out = new StringBuilder();
        out.append(dsl.fetchValue("SELECT version()")).append("\n");
        out.append(String.format(
                "bookings: %s, accounts: %s, categories: %s, years 2011-2026%n%n",
                dsl.fetchValue("SELECT count(*) FROM booking"),
                dsl.fetchValue("SELECT count(*) FROM account"),
                dsl.fetchValue("SELECT count(*) FROM category")));

        long mainId = ((Number) dsl.fetchValue(
                        "SELECT id FROM category WHERE kind = 'expense' AND is_main ORDER BY id LIMIT 1"))
                .longValue();
        List<String> failures = new ArrayList<>();
        measure(
                out,
                failures,
                "year(EXPENSE, PRIVATE, 2025)",
                () -> report.year(ReportKind.EXPENSE, Scope.PRIVATE, 2025));
        measure(
                out,
                failures,
                "year(INCOME, PRIVATE, 2025)",
                () -> report.year(ReportKind.INCOME, Scope.PRIVATE, 2025));
        measure(
                out,
                failures,
                "year(EXPENSE, BUSINESS, 2025)",
                () -> report.year(ReportKind.EXPENSE, Scope.BUSINESS, 2025));
        measure(out, failures, "years(PRIVATE)", () -> report.years(Scope.PRIVATE));
        measure(
                out,
                failures,
                "cell(total, year 2025)",
                () -> report.cell(Cell.total(ReportKind.EXPENSE, Scope.PRIVATE, 2025, null)));
        measure(
                out,
                failures,
                "cell(main, March 2025)",
                () -> report.cell(Cell.main(ReportKind.EXPENSE, Scope.PRIVATE, 2025, 3, mainId)));
        // WP-44 statistics
        int thisYear = statistics.today().getYear();
        measure(
                out,
                failures,
                "statistics.year(EXPENSE, current)",
                () -> statistics.year(ReportKind.EXPENSE, Scope.PRIVATE, thisYear));
        measure(
                out,
                failures,
                "statistics.year(INCOME, 2025)",
                () -> statistics.year(ReportKind.INCOME, Scope.PRIVATE, 2025));
        measure(
                out,
                failures,
                "statistics.trend(all expenses, ALL)",
                () -> statistics.trend(ReportKind.EXPENSE, Scope.PRIVATE, null, TrendRange.ALL));
        measure(
                out,
                failures,
                "statistics.trend(main, 5 years)",
                () -> statistics.trend(ReportKind.EXPENSE, Scope.PRIVATE, mainId, TrendRange.LAST_5_YEARS));
        measure(out, failures, "statistics.savingsRates(PRIVATE)", () -> statistics.savingsRates(Scope.PRIVATE));
        // WP-54 periods: "Gesamt" over all 16 years
        Period all = new Period(2011, thisYear);
        measure(out, failures, "period(EXPENSE, Gesamt)", () -> report.period(ReportKind.EXPENSE, Scope.PRIVATE, all));
        measure(
                out,
                failures,
                "period(INCOME, 2020-2024)",
                () -> report.period(ReportKind.INCOME, Scope.PRIVATE, new Period(2020, 2024)));
        measure(out, failures, "statistics.period(Gesamt)", () -> statistics.period(Scope.PRIVATE, all));
        measure(
                out,
                failures,
                "periodCell(main, Gesamt)",
                () -> report.periodCell(
                        new PeriodCell(ReportKind.EXPENSE, Scope.PRIVATE, all, null, null, mainId, null)));
        // WP-43 balance history
        measure(
                out,
                failures,
                "balances(total, PRIVATE, ALL)",
                () -> balances.forGroup(BalanceGroup.TOTAL, Scope.PRIVATE, TrendRange.ALL));
        measure(
                out,
                failures,
                "balances(account 4, 12 months)",
                () -> balances.forAccount(4, TrendRange.LAST_12_MONTHS));

        out.append("\nEXPLAIN (ANALYZE, BUFFERS) balance history (total, PRIVATE, ALL):\n");
        java.util.Set<Long> privateIds =
                new java.util.HashSet<>(dsl.fetchValues("SELECT id FROM account WHERE scope = 'private'").stream()
                        .map(v -> ((Number) v).longValue())
                        .toList());
        java.time.LocalDate day = balances.today();
        String history = dsl.renderInlined(balances.monthlyQuery(
                privateIds, day, day.getYear() * 12 + day.getMonthValue() - 1, Integer.MIN_VALUE));
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) " + history)
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));

        out.append("\nEXPLAIN (ANALYZE, BUFFERS) statistics comparison (EXPENSE, PRIVATE, current year):\n");
        String comparison = dsl.renderInlined(
                statistics.comparisonQuery(ReportKind.EXPENSE, Scope.PRIVATE, thisYear, statistics.today()));
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) " + comparison)
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));
        out.append("\nEXPLAIN (ANALYZE, BUFFERS) statistics trend (all expenses, ALL):\n");
        var c = financeflow.ledger.schema.Tables.CATEGORY.as("c");
        java.time.LocalDate today = statistics.today();
        int end = today.getYear() * 12 + today.getMonthValue() - 1;
        String trend = dsl.renderInlined(statistics.trendQuery(
                ReportFilter.base(ReportKind.EXPENSE, Scope.PRIVATE, null, today.plusDays(1), c),
                c,
                2011 * 12,
                end,
                2011 * 12));
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) " + trend)
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));

        out.append("\nEXPLAIN (ANALYZE, BUFFERS) year(EXPENSE, PRIVATE, 2025):\n");
        String sql = dsl.renderInlined(report.sumsQuery(ReportKind.EXPENSE, Scope.PRIVATE, 2025));
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) " + sql)
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));
        out.append("\nEXPLAIN (ANALYZE, BUFFERS) period(EXPENSE, PRIVATE, Gesamt):\n");
        String periodSql =
                dsl.renderInlined(report.periodQuery(ReportKind.EXPENSE, Scope.PRIVATE, all, statistics.today()));
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) " + periodSql)
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));
        out.append("\nEXPLAIN (ANALYZE, BUFFERS) years(PRIVATE):\n");
        dsl.fetch("EXPLAIN (ANALYZE, BUFFERS) SELECT DISTINCT extract(year FROM b.booking_date) FROM booking b"
                        + " JOIN account a ON a.id = b.account_id"
                        + " WHERE b.kind IN ('income', 'expense') AND a.scope = 'private'")
                .forEach(r -> out.append("  ").append(r.get(0)).append('\n'));

        Files.createDirectories(OUT.getParent());
        Files.writeString(OUT, out, StandardCharsets.UTF_8);
        System.out.println(out);
        assertThat(failures).as("p95 over " + P95_LIMIT_MS + " ms").isEmpty();
    }

    private static void measure(StringBuilder out, List<String> failures, String name, Supplier<?> query) {
        for (int i = 0; i < WARMUP; i++) {
            query.get();
        }
        List<Long> micros = new ArrayList<>();
        for (int i = 0; i < RUNS; i++) {
            long start = System.nanoTime();
            query.get();
            micros.add((System.nanoTime() - start) / 1_000);
        }
        Collections.sort(micros);
        double p50 = micros.get(RUNS / 2) / 1000.0;
        double p95 = micros.get((int) Math.ceil(RUNS * 0.95) - 1) / 1000.0;
        out.append(String.format("%-32s p50 %7.1f ms   p95 %7.1f ms%n", name, p50, p95));
        if (p95 >= P95_LIMIT_MS) {
            failures.add(name);
        }
    }

    /** ~10× today's volume: 15 accounts (3 business), ~100 categories, 150k bookings over 16 years. */
    private void seed() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        dsl.execute("SELECT setseed(0.25)");
        dsl.execute("""
                INSERT INTO account (name, kind, scope, is_top_level)
                SELECT 'Konto ' || i, 'checking', CASE WHEN i <= 3 THEN 'business' ELSE 'private' END, true
                FROM generate_series(1, 15) i""");
        dsl.execute("""
                INSERT INTO category (name, kind, is_main, cost_type)
                SELECT 'Ausgabe ' || i, 'expense', true, CASE WHEN i % 3 = 0 THEN 'fixed' ELSE 'variable' END
                FROM generate_series(1, 15) i""");
        dsl.execute("""
                INSERT INTO category (name, kind, parent_id, is_main, parent_is_main)
                SELECT 'Unter ' || m.id || '.' || j, 'expense', m.id, false, true
                FROM category m, generate_series(1, 5) j WHERE m.kind = 'expense'""");
        dsl.execute("""
                INSERT INTO category (name, kind, is_main)
                SELECT 'Einnahme ' || i, 'income', true FROM generate_series(1, 6) i""");
        dsl.execute("""
                INSERT INTO category (name, kind, parent_id, is_main, parent_is_main)
                SELECT 'Quelle ' || m.id || '.' || j, 'income', m.id, false, true
                FROM category m, generate_series(1, 2) j WHERE m.kind = 'income' AND m.is_main""");
        bookings("expense", 120_000, 20_000);
        bookings("income", 15_000, 300_000);
        dsl.execute("""
                INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)
                SELECT 'transfer', d, 1 + (random() * 100000)::int, a, CASE WHEN a = 15 THEN 14 ELSE a + 1 END
                FROM (SELECT date '2011-01-01' + (random() * 5843)::int AS d, 1 + floor(random() * 15)::int AS a
                      FROM generate_series(1, 12000)) t""");
        dsl.execute("""
                INSERT INTO booking (kind, booking_date, amount, account_id, direction)
                SELECT 'correction', date '2011-01-01' + (random() * 5843)::int, 1 + (random() * 5000)::int,
                       1 + floor(random() * 15)::int, CASE WHEN random() < 0.5 THEN 'increase' ELSE 'decrease' END
                FROM generate_series(1, 3000)""");
        dsl.execute("ANALYZE");
    }

    private void bookings(String kind, int count, int maxCents) {
        dsl.execute(String.format("""
                INSERT INTO booking (kind, booking_date, amount, account_id, category_id)
                SELECT '%1$s', date '2011-01-01' + (random() * 5843)::int, 1 + (random() * %2$d)::int,
                       1 + floor(random() * 15)::int, c.ids[1 + floor(random() * array_length(c.ids, 1))::int]
                FROM generate_series(1, %3$d), (SELECT array_agg(id) AS ids FROM category WHERE kind = '%1$s') c""", kind, maxCents, count));
    }
}
