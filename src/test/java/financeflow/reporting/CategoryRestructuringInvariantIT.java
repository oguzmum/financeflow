package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.PostgresTestConfiguration;
import financeflow.ledger.BookingService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.RestructurePreview;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.shared.Money;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * QA-4 for WP-45 on the WP-25 random dataset: after random merges, moves and re-assignments (rejected ones included)
 * the year totals per kind and scope are unchanged, and every booking still satisfies ADR-0004 rules 1-4. Main-category
 * and cost-type subtotals may shift (SCD type 1); the grand totals may not.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class CategoryRestructuringInvariantIT {

    private static final List<Integer> YEARS = List.of(2023, 2024, 2025);

    @Autowired
    private IncomeExpenseReport report;

    @Autowired
    private CategoryService categories;

    @Autowired
    private BookingService bookings;

    @Autowired
    private DSLContext dsl;

    @BeforeEach
    void seed() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        long giro = account("Giro", "private");
        long bar = account("Bar", "private");
        long firma = account("Firma", "business");
        List<Long> expenses = new ArrayList<>();
        List<Long> incomes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            long main = category("Ausgabe " + i, "expense", null, i % 2 == 0 ? "fixed" : "variable", i == 4);
            expenses.add(main);
            for (int j = 0; j < i; j++) {
                // "Gleich 0" exists under several mains: main → main merges have same-name subs to merge
                expenses.add(category(j == 0 ? "Gleich 0" : "Unter " + i + "." + j, "expense", main, null, j == 2));
            }
            long incomeMain = category("Einnahme " + i, "income", null, null, false);
            incomes.add(incomeMain);
            if (i % 2 == 1) {
                incomes.add(category("Quelle " + i, "income", incomeMain, null, false));
            }
        }
        dsl.execute("SELECT setseed(0.45)");
        randomBookings("expense", 2_000, expenses, giro, bar, firma);
        randomBookings("income", 400, incomes, giro, bar, firma);
        dsl.execute(String.format("""
                INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)
                SELECT 'transfer', date '2023-01-01' + (random() * 1094)::int, 1 + (random() * 50000)::int, %d, %d
                FROM generate_series(1, 200)""", giro, bar));
    }

    @Test
    void yearTotalsSurviveRandomRestructuring() {
        Map<String, Money> before = totals();
        assertThat(before.values()).anyMatch(m -> !m.isZero());
        Random random = new Random(45);
        int applied = 0;
        int rejected = 0;
        for (int step = 0; step < 40; step++) {
            List<CategoryDetails> all = categories.list();
            CategoryDetails a = all.get(random.nextInt(all.size()));
            CategoryDetails b = all.get(random.nextInt(all.size()));
            try {
                switch (random.nextInt(3)) {
                    case 0 -> {
                        RestructurePreview dry = categories.merge(a.id(), b.id(), true, null);
                        RestructurePreview real = categories.merge(a.id(), b.id(), false, null);
                        assertThat(real).isEqualTo(dry);
                    }
                    case 1 -> categories.move(a.id(), b.id(), false, null);
                    default -> {
                        List<Long> own = dsl.fetch("SELECT id FROM booking WHERE category_id = ?", a.id())
                                .getValues(0, Long.class);
                        List<Long> picked =
                                own.stream().filter(id -> random.nextBoolean()).toList();
                        bookings.reassignCategory(picked.isEmpty() ? own : picked, b.id(), false);
                    }
                }
                applied++;
            } catch (LedgerRuleViolation e) {
                rejected++; // rolled back as a whole; the checks below prove it
            }
            assertThat(totals()).as("after step %d", step).isEqualTo(before);
            assertRulesHold();
        }
        assertThat(applied).isGreaterThan(5);
        assertThat(rejected).isGreaterThan(0);
    }

    private Map<String, Money> totals() {
        Map<String, Money> totals = new HashMap<>();
        for (int year : YEARS) {
            for (ReportKind kind : ReportKind.values()) {
                for (Scope scope : Scope.values()) {
                    totals.put(
                            kind + " " + scope + " " + year,
                            report.year(kind, scope, year).total().year());
                }
            }
        }
        return totals;
    }

    /** ADR-0004 rules 1-4, checked on the data (the schema enforces them too; this proves nothing slipped past). */
    private void assertRulesHold() {
        assertThat(count("SELECT count(*) FROM category c JOIN category p ON p.id = c.parent_id"
                        + " WHERE p.parent_id IS NOT NULL OR p.kind <> c.kind"))
                .as("rule 1: two levels, same kind")
                .isZero();
        assertThat(count("SELECT count(*) FROM category"
                        + " WHERE (cost_type IS NOT NULL) <> (kind = 'expense' AND parent_id IS NULL)"))
                .as("rule 2: cost type on expense mains only")
                .isZero();
        assertThat(count("SELECT count(*) FROM booking b LEFT JOIN category c ON c.id = b.category_id"
                        + " WHERE b.kind IN ('income', 'expense') AND (c.id IS NULL OR c.kind <> b.kind)"))
                .as("rules 3-4: every income/expense has a category of its kind")
                .isZero();
    }

    private long count(String sql) {
        return ((Number) dsl.fetchValue(sql)).longValue();
    }

    private long account(String name, String scope) {
        return ((Number) dsl.fetchValue(
                        "INSERT INTO account (name, kind, scope, is_top_level) VALUES (?, 'checking', ?, true)"
                                + " RETURNING id",
                        name,
                        scope))
                .longValue();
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

    private void randomBookings(String kind, int count, List<Long> categoryIds, long... accounts) {
        dsl.execute(String.format(
                """
                INSERT INTO booking (kind, booking_date, amount, account_id, category_id)
                SELECT '%s', date '2023-01-01' + (random() * 1094)::int, 1 + (random() * 20000)::int,
                       (ARRAY[%s])[1 + floor(random() * %d)::int], (ARRAY[%s])[1 + floor(random() * %d)::int]
                FROM generate_series(1, %d)""",
                kind,
                LongStream.of(accounts).mapToObj(Long::toString).collect(Collectors.joining(",")),
                accounts.length,
                categoryIds.stream().map(Object::toString).collect(Collectors.joining(",")),
                categoryIds.size(),
                count));
    }
}
