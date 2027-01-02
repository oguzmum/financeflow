package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.PostgresTestConfiguration;
import financeflow.ledger.LedgerQueries;
import financeflow.planning.TestClock;
import financeflow.reporting.BalanceHistory.Month;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The balance history (WP-43) against a real PostgreSQL. "Today" is 18 November 2026 (Europe/Berlin): the current month
 * counts up to then, later bookings don't count.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class BalanceHistoryReportIT {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 18);
    private static final TrendRange M12 = TrendRange.LAST_12_MONTHS;
    private static final TrendRange ALL = TrendRange.ALL;

    @Autowired
    private BalanceHistoryReport history;

    @Autowired
    private LedgerQueries ledger;

    @Autowired
    private TestClock clock;

    @Autowired
    private DSLContext dsl;

    private long salary;
    private long food;

    @BeforeEach
    void setUp() {
        clock.setToday(TODAY);
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        salary = ((Number) dsl.fetchValue(
                        "INSERT INTO category (name, kind, is_main) VALUES ('Gehalt', 'income', true) RETURNING id"))
                .longValue();
        food = ((Number) dsl.fetchValue("INSERT INTO category (name, kind, is_main, cost_type)"
                        + " VALUES ('Essen', 'expense', true, 'variable') RETURNING id"))
                .longValue();
    }

    @Nested
    class SingleAccount {

        long giro, tagesgeld;

        @BeforeEach
        void seed() {
            giro = account("Girokonto", "checking", "private", null);
            tagesgeld = account("Tagesgeld", "savings", "private", giro);
            income("2026-08-05", 100_000, giro);
            // nothing in September
            expense("2026-10-02", 20_000, giro);
            transfer("2026-10-15", 30_000, giro, tagesgeld);
            expense("2026-11-18", 1_000, giro); // today counts
            expense("2026-11-19", 5_000, giro); // tomorrow doesn't
            expense("2026-12-01", 5_000, giro);
        }

        @Test
        void carriesTheBalanceForwardThroughMonthsWithoutBookings() {
            BalanceHistory h = history.forAccount(giro, M12);

            assertThat(h.account().name()).isEqualTo("Girokonto");
            assertThat(h.group()).isNull();
            assertThat(h.scope()).isEqualTo(Scope.PRIVATE);
            assertThat(h.openingDate()).isEqualTo(LocalDate.of(2026, 7, 31));
            assertThat(h.openingBalance()).isEqualTo(Money.ZERO);
            assertThat(h.months())
                    .extracting(Month::month)
                    .containsExactly(ym(2026, 8), ym(2026, 9), ym(2026, 10), ym(2026, 11));
            assertThat(cents(h.months(), Month::endBalance)).containsExactly(100_000L, 100_000L, 50_000L, 49_000L);
            assertThat(cents(h.months(), Month::change)).containsExactly(100_000L, 0L, -50_000L, -1_000L);
            Month september = h.months().get(1);
            assertThat(september.inflows()).isEqualTo(Money.ZERO);
            assertThat(september.outflows()).isEqualTo(Money.ZERO);
            assertThat(september.to()).isEqualTo(LocalDate.of(2026, 9, 30));
        }

        @Test
        void currentMonthRunsUpToTodayAndExcludesFutureBookings() {
            Month november = history.forAccount(giro, M12).months().getLast();

            assertThat(november.current()).isTrue();
            assertThat(november.to()).isEqualTo(TODAY);
            assertThat(november.outflows()).isEqualTo(Money.ofCents(-1_000));
            assertThat(november.endBalance()).isEqualTo(Money.ofCents(49_000));
        }

        @Test
        void countsATransferOnBothSides() {
            Month giroOctober = history.forAccount(giro, M12).months().get(2);
            assertThat(giroOctober.inflows()).isEqualTo(Money.ZERO);
            assertThat(giroOctober.outflows()).isEqualTo(Money.ofCents(-50_000));

            BalanceHistory sub = history.forAccount(tagesgeld, M12);
            assertThat(sub.months()).extracting(Month::month).containsExactly(ym(2026, 10), ym(2026, 11));
            assertThat(sub.months().getFirst().inflows()).isEqualTo(Money.ofCents(30_000));
            assertThat(sub.months().getLast().endBalance()).isEqualTo(Money.ofCents(30_000));
        }

        @Test
        void showsCorrectionsInTheirOwnColumn() {
            assertThat(history.forAccount(giro, M12).hasCorrections()).isFalse();
            correction("2026-09-10", 2_500, giro, "decrease");
            correction("2026-09-12", 1_000, giro, "increase");

            BalanceHistory h = history.forAccount(giro, M12);
            Month september = h.months().get(1);
            assertThat(h.hasCorrections()).isTrue();
            assertThat(september.corrections()).isEqualTo(Money.ofCents(-1_500));
            assertThat(september.inflows()).isEqualTo(Money.ZERO);
            assertThat(september.outflows()).isEqualTo(Money.ZERO);
            assertThat(september.endBalance()).isEqualTo(Money.ofCents(98_500));
        }

        @Test
        void aShorterRangeOnlyCutsTheOutput() {
            income("2020-01-10", 7_000, giro);

            BalanceHistory h = history.forAccount(giro, M12);
            assertThat(h.months()).hasSize(12);
            assertThat(h.months().getFirst().month()).isEqualTo(ym(2025, 12));
            assertThat(h.openingDate()).isEqualTo(LocalDate.of(2025, 11, 30));
            assertThat(h.openingBalance()).isEqualTo(Money.ofCents(7_000));
            assertThat(h.months().getLast().endBalance()).isEqualTo(Money.ofCents(56_000));

            BalanceHistory all = history.forAccount(giro, ALL);
            assertThat(all.months().getFirst().month()).isEqualTo(ym(2020, 1));
            assertThat(all.months()).hasSize(83);
            assertThat(all.openingBalance()).isEqualTo(Money.ZERO);
            assertThat(history.forAccount(giro, TrendRange.LAST_5_YEARS).months())
                    .hasSize(60);
        }

        @Test
        void anAccountWithoutBookingsHasNoRows() {
            long empty = account("Leer", "cash", "private", null);
            expense("2026-12-24", 1_000, empty); // only in the future

            BalanceHistory h = history.forAccount(empty, M12);
            assertThat(h.months()).isEmpty();
            assertThat(h.openingDate()).isNull();
        }

        @Test
        void rejectsAnUnknownAccount() {
            assertThatThrownBy(() -> history.forAccount(999, M12))
                    .isInstanceOf(InvalidBalanceHistoryRequest.class)
                    .hasMessageContaining("999");
        }
    }

    @Nested
    class Sums {

        long giro, notgroschen, depot, alt, firma;

        @BeforeEach
        void seed() {
            giro = account("Girokonto", "checking", "private", null);
            notgroschen = account("Notgroschen", "savings", "private", giro);
            depot = account("Depot", "brokerage", "private", null);
            alt = account("Tagesgeld alt", "savings", "private", null);
            firma = account("Firma", "checking", "business", null);

            income("2025-01-10", 200_000, alt);
            transfer("2025-03-05", 200_000, alt, giro); // closes the old account
            dsl.execute("UPDATE account SET closed_on = ? WHERE id = ?", LocalDate.of(2025, 3, 31), alt);
            income("2026-10-01", 300_000, giro);
            transfer("2026-10-02", 50_000, giro, notgroschen); // inside Liquide
            transfer("2026-10-03", 40_000, giro, depot); // Liquide → Depots
            expense("2026-10-20", 10_000, giro);
            income("2026-10-01", 999_999, firma);
            transfer("2026-11-02", 1_000, firma, giro); // crosses the scopes
        }

        @Test
        void transfersInsideASumCancelAndGiroToDepotShiftsLiquideToDepots() {
            BalanceHistory total = history.forGroup(BalanceGroup.TOTAL, Scope.PRIVATE, M12);
            Month october = month(total, 2026, 10);
            assertThat(october.inflows()).isEqualTo(Money.ofCents(300_000));
            assertThat(october.outflows()).isEqualTo(Money.ofCents(-10_000));
            assertThat(october.endBalance()).isEqualTo(Money.ofCents(490_000));
            assertThat(october.liquid()).isEqualTo(Money.ofCents(450_000));
            assertThat(october.brokerage()).isEqualTo(Money.ofCents(40_000));

            Month liquidOctober = month(history.forGroup(BalanceGroup.LIQUID, Scope.PRIVATE, M12), 2026, 10);
            assertThat(liquidOctober.inflows()).isEqualTo(Money.ofCents(300_000));
            assertThat(liquidOctober.outflows()).isEqualTo(Money.ofCents(-50_000)); // to Depot and the expense
            assertThat(liquidOctober.liquid()).isNull();

            Month depotOctober = month(history.forGroup(BalanceGroup.BROKERAGE, Scope.PRIVATE, M12), 2026, 10);
            assertThat(depotOctober.inflows()).isEqualTo(Money.ofCents(40_000));
            assertThat(depotOctober.endBalance()).isEqualTo(Money.ofCents(40_000));
        }

        @Test
        void scopesAreNotMixed() {
            Month november = history.forGroup(BalanceGroup.TOTAL, Scope.PRIVATE, M12)
                    .months()
                    .getLast();
            assertThat(november.inflows()).isEqualTo(Money.ofCents(1_000)); // from the business account
            assertThat(november.endBalance()).isEqualTo(Money.ofCents(491_000));

            BalanceHistory business = history.forGroup(BalanceGroup.TOTAL, Scope.BUSINESS, M12);
            assertThat(business.accounts())
                    .extracting(BalanceHistory.Account::name)
                    .containsExactly("Firma");
            assertThat(business.months().getLast().endBalance()).isEqualTo(Money.ofCents(998_999));
        }

        @Test
        void aClosedAccountEndsWithItsMonthAndStaysInThePastTotals() {
            BalanceHistory own = history.forAccount(alt, M12);
            assertThat(own.months()).extracting(Month::month).containsExactly(ym(2025, 1), ym(2025, 2), ym(2025, 3));
            assertThat(own.months().getLast().current()).isFalse();
            assertThat(cents(own.months(), Month::endBalance)).containsExactly(200_000L, 200_000L, 0L);

            BalanceHistory total = history.forGroup(BalanceGroup.TOTAL, Scope.PRIVATE, ALL);
            assertThat(total.accounts())
                    .extracting(BalanceHistory.Account::name)
                    .contains("Tagesgeld alt");
            assertThat(month(total, 2025, 2).endBalance()).isEqualTo(Money.ofCents(200_000));
            // the transfer from the old account to the Girokonto stays inside the sum
            assertThat(month(total, 2025, 3).inflows()).isEqualTo(Money.ZERO);
            assertThat(month(total, 2025, 3).outflows()).isEqualTo(Money.ZERO);
            assertThat(month(total, 2025, 3).endBalance()).isEqualTo(Money.ofCents(200_000));
        }
    }

    /** Random data: every month of every selection keeps the invariant, the last row matches the ledger. */
    @Nested
    class Invariant {

        List<Long> accounts;

        @BeforeEach
        void seed() {
            long giro = account("Giro", "checking", "private", null);
            long sub = account("Sub", "savings", "private", giro);
            long depot = account("Depot", "brokerage", "private", null);
            long bar = account("Bar", "cash", "private", null);
            long firma = account("Firma", "checking", "business", null);
            long firmaDepot = account("Firmendepot", "brokerage", "business", null);
            accounts = List.of(giro, sub, depot, bar, firma, firmaDepot);
            String ids = "ARRAY[" + giro + "," + sub + "," + depot + "," + bar + "," + firma + "," + firmaDepot + "]";
            dsl.execute("SELECT setseed(0.43)");
            dsl.execute(String.format("""
                    INSERT INTO booking (kind, booking_date, amount, account_id, category_id)
                    SELECT k, d, 1 + (random() * 100000)::int, a, CASE WHEN k = 'income' THEN %2$d ELSE %3$d END
                    FROM (SELECT CASE WHEN random() < 0.8 THEN 'expense' ELSE 'income' END AS k,
                                 date '2019-08-01' + (random() * 2700)::int AS d,
                                 (%1$s)[1 + floor(random() * 6)::int] AS a
                          FROM generate_series(1, 2000)) x""", ids, salary, food));
            dsl.execute(String.format("""
                    INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)
                    SELECT 'transfer', d, 1 + (random() * 50000)::int, f, CASE WHEN t = f THEN (%1$s)[1 + (t %% 6)] ELSE t END
                    FROM (SELECT date '2019-08-01' + (random() * 2700)::int AS d,
                                 (%1$s)[1 + floor(random() * 6)::int] AS f, (%1$s)[1 + floor(random() * 6)::int] AS t
                          FROM generate_series(1, 400)) x""", ids));
            dsl.execute(String.format("""
                    INSERT INTO booking (kind, booking_date, amount, account_id, direction)
                    SELECT 'correction', date '2019-08-01' + (random() * 2700)::int, 1 + (random() * 5000)::int,
                           (%1$s)[1 + floor(random() * 6)::int], CASE WHEN random() < 0.5 THEN 'increase' ELSE 'decrease' END
                    FROM generate_series(1, 100)""", ids));
        }

        @Test
        void everyMonthOfEverySelectionAddsUp() {
            int checked = 0;
            for (Scope scope : Scope.values()) {
                for (BalanceGroup group : BalanceGroup.values()) {
                    checked += assertInvariant(history.forGroup(group, scope, ALL));
                }
                BalanceHistory total = history.forGroup(BalanceGroup.TOTAL, scope, ALL);
                for (Month m : total.months()) {
                    assertThat(m.liquid().plus(m.brokerage())).isEqualTo(m.endBalance());
                }
            }
            for (long id : accounts) {
                checked += assertInvariant(history.forAccount(id, ALL));
                checked += assertInvariant(history.forAccount(id, TrendRange.LAST_5_YEARS));
            }
            assertThat(checked).isGreaterThan(500);
        }

        @Test
        void theLastMonthEndBalanceEqualsTheLedgerBalanceToday() {
            Map<Long, Money> balances = ledger.balances(TODAY);
            for (long id : accounts) {
                BalanceHistory h = history.forAccount(id, M12);
                assertThat(h.months().getLast().endBalance())
                        .as("account %d", id)
                        .isEqualTo(balances.getOrDefault(id, Money.ZERO));
            }
        }

        private int assertInvariant(BalanceHistory h) {
            Money previous = h.openingBalance();
            for (Month m : h.months()) {
                Money flows = m.inflows().plus(m.outflows()).plus(m.corrections());
                assertThat(m.endBalance().minus(previous)).as("%s", m.month()).isEqualTo(flows);
                assertThat(m.change()).isEqualTo(flows);
                assertThat(m.inflows().cents()).isNotNegative();
                assertThat(m.outflows().cents()).isNotPositive();
                previous = m.endBalance();
            }
            return h.months().size();
        }
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private long account(String name, String kind, String scope, Long parent) {
        return ((Number) dsl.fetchValue(
                        "INSERT INTO account (name, kind, scope, is_top_level, parent_id, parent_is_top)"
                                + " VALUES (?, ?, ?, ?, ?, ?) RETURNING id",
                        name,
                        kind,
                        scope,
                        parent == null,
                        parent,
                        parent == null ? null : Boolean.TRUE))
                .longValue();
    }

    private void income(String date, long cents, long account) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, category_id) VALUES ('income', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                account,
                salary);
    }

    private void expense(String date, long cents, long account) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, category_id) VALUES ('expense', ?, ?, ?, ?)",
                LocalDate.parse(date),
                cents,
                account,
                food);
    }

    private void transfer(String date, long cents, long from, long to) {
        dsl.execute(
                "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id) VALUES ('transfer', ?, ?, ?, ?)",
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

    private static YearMonth ym(int year, int month) {
        return YearMonth.of(year, month);
    }

    private static Month month(BalanceHistory h, int year, int month) {
        return h.months().stream()
                .filter(m -> m.month().equals(ym(year, month)))
                .findFirst()
                .orElseThrow();
    }

    private static List<Long> cents(List<Month> months, java.util.function.Function<Month, Money> value) {
        return months.stream().map(m -> value.apply(m).cents()).toList();
    }
}
