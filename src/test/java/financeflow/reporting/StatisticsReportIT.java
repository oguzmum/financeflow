package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.PostgresTestConfiguration;
import financeflow.reporting.TrendStatistics.Month;
import financeflow.reporting.YearReport.Group;
import financeflow.reporting.YearReport.MainCategory;
import financeflow.reporting.YearReport.Row;
import financeflow.reporting.YearStatistics.Change;
import financeflow.reporting.YearStatistics.ComparisonMain;
import financeflow.reporting.YearStatistics.ComparisonRow;
import financeflow.reporting.YearStatistics.MainShare;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The statistics (WP-44) against a real PostgreSQL. "Today" is 18 November 2026 (Europe/Berlin): the current year
 * counts up to then, later bookings don't count.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import({PostgresTestConfiguration.class, StatisticsReportIT.Today.class})
class StatisticsReportIT {

    private static final ReportKind EXPENSE = ReportKind.EXPENSE;
    private static final ReportKind INCOME = ReportKind.INCOME;
    private static final Scope PRIVATE = Scope.PRIVATE;
    private static final Scope BUSINESS = Scope.BUSINESS;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 18);

    @Autowired
    private StatisticsReport statistics;

    @Autowired
    private IncomeExpenseReport report;

    @Autowired
    private DSLContext dsl;

    @TestConfiguration(proxyBeanMethods = false)
    static class Today {

        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-11-18T10:00:00Z"), ZoneOffset.UTC);
        }
    }

    private void truncate() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
    }

    /** Three years computed by hand: 2024 (from March), 2025 and 2026 up to 18 November. */
    @Nested
    class HandChecked {

        long giro, firma;
        long wohnen, miete, essen, cafe, freizeit, bildung, alt, altkram, gehalt;

        @BeforeEach
        void seed() {
            truncate();
            giro = account("Giro", "private");
            firma = account("Firma", "business");
            wohnen = category("Wohnen", "expense", null, "fixed", false);
            miete = category("Miete", "expense", wohnen, null, false);
            essen = category("Essen", "expense", null, "variable", false);
            cafe = category("Café", "expense", essen, null, false);
            freizeit = category("Hobby", "expense", null, "variable", false);
            bildung = category("Bildung", "expense", null, "variable", false);
            alt = category("Alt", "expense", null, "variable", true);
            altkram = category("Altkram", "expense", alt, null, true);
            gehalt = category("Gehalt", "income", null, null, false);

            // 2024: the scope's first booking is in March
            income("2024-03-10", 100_000, giro, gehalt);
            expense("2024-03-01", 50_000, giro, miete);
            // 2025
            expense("2025-01-01", 80_000, giro, miete);
            expense("2025-06-01", 80_000, giro, miete);
            expense("2025-02-10", 2_000, giro, cafe);
            expense("2025-03-05", 1_000, giro, essen); // on the main category itself
            expense("2025-07-01", 10_000, giro, freizeit);
            expense("2025-05-01", 3_000, giro, altkram); // archived since
            income("2025-01-28", 300_000, giro, gehalt);
            income("2025-07-28", 300_000, giro, gehalt);
            book("transfer", "2025-01-05", 5_000, giro, null);
            book("correction", "2025-01-31", 100_000, giro, null);
            // 2026 up to today
            expense("2026-01-01", 80_000, giro, miete);
            expense("2026-11-01", 90_000, giro, miete);
            expense("2026-02-10", 3_000, giro, cafe);
            expense("2026-11-18", 500, giro, cafe); // today counts
            expense("2026-07-01", 4_000, giro, freizeit);
            expense("2026-04-01", 2_400, giro, bildung); // new: nothing in 2025
            income("2026-01-28", 300_000, giro, gehalt);
            income("2026-10-28", 310_000, giro, gehalt);
            // after today: don't count
            expense("2026-11-20", 80_000, giro, miete);
            expense("2026-12-01", 999, giro, bildung);
            income("2026-11-30", 300_000, giro, gehalt);
            // business
            expense("2026-03-01", 7_777, firma, miete);
            income("2026-03-02", 12_345, firma, gehalt);
            // renamed after the bookings: the history follows the category (ADR-0004)
            dsl.execute("UPDATE category SET name = 'Freizeit' WHERE id = ?", freizeit);
        }

        @Test
        void comparesTheCurrentYearUpToTodayWithTheWholePreviousYear() {
            YearStatistics y = statistics.year(EXPENSE, PRIVATE, 2026);

            assertThat(y.current()).isTrue();
            assertThat(y.cutoff()).isEqualTo(TODAY);
            assertThat(y.hasPrevious()).isTrue();
            assertChange(y.comparison().total(), 179_900, 176_000, "2.2");
            assertThat(y.comparison().mains())
                    .extracting(ComparisonMain::name)
                    .containsExactly("Wohnen", "Freizeit", "Alt", "Bildung", "Essen"); // by |Δ|
            ComparisonMain w = main(y, "Wohnen");
            assertChange(w.values(), 170_000, 160_000, "6.3");
            assertThat(w.costType()).isEqualTo(CostType.FIXED);
            assertChange(main(y, "Freizeit").values(), 4_000, 10_000, "-60.0");
            ComparisonMain a = main(y, "Alt");
            assertThat(a.archived()).isTrue();
            assertChange(a.values(), 0, 3_000, "-100.0");
            assertThat(a.rows())
                    .singleElement()
                    .satisfies(r -> assertThat(r.archived()).isTrue());
            assertChange(main(y, "Bildung").values(), 2_400, 0, null); // "neu"

            ComparisonMain e = main(y, "Essen");
            assertChange(e.values(), 3_500, 3_000, "16.7");
            assertThat(e.rows()).extracting(ComparisonRow::name).containsExactly("Café", null);
            assertChange(e.rows().get(0).values(), 3_500, 2_000, "75.0");
            assertChange(e.rows().get(1).values(), 0, 1_000, "-100.0"); // "(ohne Unterkategorie)"
            assertThat(e.rows().get(1).categoryId()).isEqualTo(essen);

            assertThat(y.comparison().costTypes())
                    .satisfiesExactly(
                            fixed -> assertChange(fixed.values(), 170_000, 160_000, "6.3"),
                            variable -> assertChange(variable.values(), 9_900, 16_000, "-38.1"));
        }

        @Test
        void monthlyTotalsStopAtTheCurrentMonth() {
            YearStatistics y = statistics.year(EXPENSE, PRIVATE, 2026);

            assertThat(y.monthly().current())
                    .containsExactlyElementsOf(cents(80_000, 3_000, 0, 2_400, 0, 0, 4_000, 0, 0, 0, 90_500));
            assertThat(y.monthly().previous())
                    .containsExactlyElementsOf(cents(80_000, 2_000, 1_000, 0, 3_000, 80_000, 10_000, 0, 0, 0, 0, 0));
        }

        @Test
        void sharesArePercentOfTheYearLargestFirst() {
            YearStatistics.Shares s = statistics.year(EXPENSE, PRIVATE, 2026).shares();

            assertThat(s.total()).isEqualTo(Money.ofCents(179_900));
            assertThat(s.mains()).extracting(MainShare::name).containsExactly("Wohnen", "Freizeit", "Essen", "Bildung");
            assertThat(s.mains())
                    .extracting(MainShare::percent)
                    .containsExactly(pct("94.5"), pct("2.2"), pct("1.9"), pct("1.3"));
            assertThat(s.costTypes())
                    .satisfiesExactly(
                            fixed -> assertThat(fixed.percent()).isEqualTo(pct("94.5")),
                            variable -> assertThat(variable.percent()).isEqualTo(pct("5.5")));
        }

        @Test
        void averagesUseFullMonthsOnlyAndSavingsRateComparesWithThePreviousYear() {
            YearStatistics.KeyFigures k =
                    statistics.year(EXPENSE, PRIVATE, 2026).keyFigures();

            assertThat(k.months()).isEqualTo(10); // November is running
            assertThat(k.previousMonths()).isEqualTo(12);
            assertThat(k.expense().sum()).isEqualTo(Money.ofCents(179_900)); // the sum includes November
            assertThat(k.expense().average()).isEqualTo(Money.ofCents(17_990));
            assertThat(k.expense().previousAverage()).isEqualTo(Money.ofCents(14_667));
            assertThat(k.expense().averageChange()).isEqualTo(Money.ofCents(3_323));
            assertThat(k.income().average()).isEqualTo(Money.ofCents(61_000));
            assertThat(k.income().previousAverage()).isEqualTo(Money.ofCents(50_000));
            assertThat(k.fixed().average()).isEqualTo(Money.ofCents(17_000));
            assertThat(k.variable().previousAverage()).isEqualTo(Money.ofCents(1_333));
            assertThat(k.savingsRate()).isEqualTo(pct("70.5"));
            assertThat(k.previousSavingsRate()).isEqualTo(pct("70.7"));
            assertThat(k.savingsRateChange()).isEqualTo(pct("-0.2"));
        }

        @Test
        void theFirstYearIsDividedByItsOwnMonths() {
            YearStatistics y = statistics.year(INCOME, PRIVATE, 2024);

            assertThat(y.current()).isFalse();
            assertThat(y.cutoff()).isEqualTo(LocalDate.of(2024, 12, 31));
            assertThat(y.hasPrevious()).isFalse();
            assertThat(y.keyFigures().months()).isEqualTo(10); // March to December
            assertThat(y.keyFigures().previousMonths()).isZero();
            assertThat(y.keyFigures().income().average()).isEqualTo(Money.ofCents(10_000));
            assertThat(y.keyFigures().income().previousAverage()).isNull();
            assertThat(y.comparison().costTypes()).isEmpty();
            assertThat(y.shares().costTypes()).isEmpty();
            assertChange(y.comparison().total(), 100_000, 0, null);
        }

        @Test
        void scopesAreNotMixed() {
            YearStatistics business = statistics.year(EXPENSE, BUSINESS, 2026);

            assertChange(business.comparison().total(), 7_777, 0, null);
            assertThat(business.keyFigures().months()).isEqualTo(8); // first booking in March, November running
            assertThat(business.keyFigures().income().sum()).isEqualTo(Money.ofCents(12_345));
            assertThat(statistics.savingsRates(BUSINESS)).singleElement().satisfies(r -> {
                assertThat(r.income()).isEqualTo(Money.ofCents(12_345));
                assertThat(r.expense()).isEqualTo(Money.ofCents(7_777));
            });
        }

        @Test
        void savingsRatePerYearNewestFirst() {
            assertThat(statistics.savingsRates(PRIVATE))
                    .satisfiesExactly(
                            y2026 -> {
                                assertThat(y2026.year()).isEqualTo(2026);
                                assertThat(y2026.current()).isTrue();
                                assertThat(y2026.income())
                                        .isEqualTo(Money.ofCents(610_000)); // not the 30 November salary
                                assertThat(y2026.result()).isEqualTo(Money.ofCents(430_100));
                                assertThat(y2026.rate()).isEqualTo(pct("70.5"));
                            },
                            y2025 -> {
                                assertThat(y2025.current()).isFalse();
                                assertThat(y2025.rate()).isEqualTo(pct("70.7"));
                            },
                            y2024 -> assertThat(y2024.rate()).isEqualTo(pct("50.0")));
        }

        @Test
        void incomeHasNoCostTypes() {
            YearStatistics y = statistics.year(INCOME, PRIVATE, 2026);

            assertThat(y.comparison().mains()).singleElement().satisfies(m -> {
                assertThat(m.name()).isEqualTo("Gehalt");
                assertChange(m.values(), 610_000, 600_000, "1.7");
            });
            assertThat(y.comparison().costTypes()).isEmpty();
        }

        @Test
        void yearWithoutDataIsRejected() {
            assertThatThrownBy(() -> statistics.year(EXPENSE, PRIVATE, 2019))
                    .isInstanceOf(InvalidStatisticsRequest.class);
        }

        @Test
        void drillDownUpToTheCutoffAddsUpToTheShownValue() {
            YearStatistics y = statistics.year(EXPENSE, PRIVATE, 2026);

            Cell wohnen2026 = Cell.main(EXPENSE, PRIVATE, 2026, null, wohnen).until(y.cutoff());
            assertThat(sum(report.cell(wohnen2026)))
                    .isEqualTo(main(y, "Wohnen").values().current());
            assertThat(sum(report.cell(Cell.total(EXPENSE, PRIVATE, 2026, 11).until(y.cutoff()))))
                    .isEqualTo(y.monthly().current().get(10));
            // without the cut-off the matrix still shows the future booking
            assertThat(sum(report.cell(Cell.main(EXPENSE, PRIVATE, 2026, null, wohnen))))
                    .isEqualTo(Money.ofCents(250_000));
        }

        @Test
        void trendOfAMainCategoryOverTwelveMonths() {
            TrendStatistics t = statistics.trend(EXPENSE, PRIVATE, essen, TrendRange.LAST_12_MONTHS);

            assertThat(t.cutoff()).isEqualTo(TODAY);
            assertThat(t.months()).hasSize(12);
            assertThat(t.months().getFirst()).isEqualTo(month(2025, 12, 0, 250, false));
            // the window reaches back before the range: March 2025 is in February 2026's average
            assertThat(t.months().get(2)).isEqualTo(month(2026, 2, 3_000, 333, false));
            assertThat(t.months().getLast()).isEqualTo(new Month(2026, 11, Money.ofCents(500), null, true));
            assertThat(t.summary().fullMonths()).isEqualTo(11);
            assertThat(t.summary().average()).isEqualTo(Money.ofCents(273));
            assertThat(t.summary().highest()).isEqualTo(t.months().get(2));
            assertThat(t.summary().lowest().sum()).isEqualTo(Money.ZERO);
            assertThat(t.years()).containsExactly(new TrendStatistics.YearSum(2026, Money.ofCents(3_500), true));
        }

        @Test
        void movingAverageNeedsTwelveMonthsOfHistory() {
            TrendStatistics t = statistics.trend(EXPENSE, PRIVATE, essen, TrendRange.ALL);

            assertThat(t.months().getFirst()).isEqualTo(month(2024, 3, 0, null, false));
            assertThat(t.months().subList(0, 11))
                    .allSatisfy(m -> assertThat(m.movingAverage()).isNull());
            assertThat(t.months().get(11)).isEqualTo(month(2025, 2, 2_000, 167, false));
            assertThat(t.years())
                    .extracting(TrendStatistics.YearSum::year, y -> y.sum().cents())
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(2026, 3_500L),
                            org.assertj.core.groups.Tuple.tuple(2025, 3_000L),
                            org.assertj.core.groups.Tuple.tuple(2024, 0L));
        }

        @Test
        void trendOfASubcategoryAndOfAllExpenses() {
            TrendStatistics cafeTrend = statistics.trend(EXPENSE, PRIVATE, cafe, TrendRange.LAST_5_YEARS);
            assertThat(cafeTrend.months()).hasSize(33); // March 2024 to November 2026: not before the first booking
            assertThat(cafeTrend.years()).extracting(y -> y.sum().cents()).containsExactly(3_500L, 2_000L, 0L);

            TrendStatistics all = statistics.trend(EXPENSE, PRIVATE, null, TrendRange.LAST_12_MONTHS);
            assertThat(all.months().getLast().sum()).isEqualTo(Money.ofCents(90_500));
        }

        @Test
        void trendRejectsUnknownAndWrongKindCategories() {
            assertThatThrownBy(() -> statistics.trend(EXPENSE, PRIVATE, gehalt, TrendRange.ALL))
                    .isInstanceOf(InvalidStatisticsRequest.class);
            assertThatThrownBy(() -> statistics.trend(INCOME, PRIVATE, 9_999L, TrendRange.ALL))
                    .isInstanceOf(InvalidStatisticsRequest.class);
        }

        @Test
        void emptyScopeHasAnEmptyTrend() {
            truncate();
            TrendStatistics t = statistics.trend(EXPENSE, PRIVATE, null, TrendRange.ALL);

            assertThat(t.months()).isEmpty();
            assertThat(t.summary().fullMonths()).isZero();
            assertThat(statistics.savingsRates(PRIVATE)).isEmpty();
        }

        @Test
        void periodHasOneColumnPerYearUpToToday() {
            PeriodReport p = report.period(EXPENSE, PRIVATE, new Period(2024, 2026));

            assertThat(p.cutoff()).isEqualTo(TODAY);
            assertThat(p.years()).containsExactly(2024, 2025, 2026);
            assertThat(p.total().years()).containsExactlyElementsOf(cents(50_000, 176_000, 179_900));
            assertThat(p.total().sum()).isEqualTo(Money.ofCents(405_900)); // not the 20 November rent
            PeriodReport.MainCategory w = periodMain(p, "Wohnen");
            assertThat(w.subtotal().years()).containsExactlyElementsOf(cents(50_000, 160_000, 170_000));
            PeriodReport.MainCategory e = periodMain(p, "Essen");
            assertThat(e.rows())
                    .extracting(PeriodReport.Row::name, r -> r.amounts().sum().cents())
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(null, 1_000L),
                            org.assertj.core.groups.Tuple.tuple("Café", 5_500L));
            assertThat(periodMain(p, "Alt").archived()).isTrue();
            assertThat(p.groups())
                    .extracting(
                            PeriodReport.Group::costType,
                            g -> g.subtotal().sum().cents())
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(CostType.FIXED, 380_000L),
                            org.assertj.core.groups.Tuple.tuple(CostType.VARIABLE, 25_900L));

            // archived without bookings in the period: gone; a past period ends on 31 December
            PeriodReport only2026 = report.period(EXPENSE, PRIVATE, new Period(2026, 2026));
            assertThat(only2026.groups().stream().flatMap(g -> g.mains().stream()))
                    .extracting(PeriodReport.MainCategory::name)
                    .doesNotContain("Alt");
            assertThat(report.period(EXPENSE, PRIVATE, new Period(2025, 2025)).cutoff())
                    .isEqualTo(LocalDate.of(2025, 12, 31));
        }

        @Test
        void periodDrillDownAddsUpToTheShownValue() {
            Period period = new Period(2024, 2026);
            PeriodReport p = report.period(EXPENSE, PRIVATE, period);

            assertThat(sum(report.periodCell(new PeriodCell(EXPENSE, PRIVATE, period, null, null, wohnen, null))))
                    .isEqualTo(periodMain(p, "Wohnen").subtotal().sum());
            assertThat(sum(report.periodCell(new PeriodCell(EXPENSE, PRIVATE, period, 2025, null, wohnen, null))))
                    .isEqualTo(Money.ofCents(160_000));
            assertThat(sum(report.periodCell(new PeriodCell(EXPENSE, PRIVATE, period, null, null, null, cafe))))
                    .isEqualTo(Money.ofCents(5_500));
            assertThat(sum(report.periodCell(
                            new PeriodCell(EXPENSE, PRIVATE, period, null, CostType.VARIABLE, null, null))))
                    .isEqualTo(Money.ofCents(25_900));
            assertThatThrownBy(() -> new PeriodCell(EXPENSE, PRIVATE, period, 2023, null, null, null))
                    .isInstanceOf(InvalidStatisticsRequest.class);
            assertThatThrownBy(() -> new Period(2026, 2024)).isInstanceOf(InvalidStatisticsRequest.class);
        }

        @Test
        void periodStatisticsAverageOverFullMonthsOnly() {
            PeriodStatistics s = statistics.period(PRIVATE, new Period(2024, 2026));

            assertThat(s.current()).isTrue();
            assertThat(s.cutoff()).isEqualTo(TODAY);
            assertThat(s.months()).isEqualTo(32); // March 2024 to October 2026
            assertThat(s.expense().sum()).isEqualTo(Money.ofCents(405_900));
            // November 2026 (90 500) is in the sum, not in the Ø: 315 400 ÷ 32
            assertThat(s.expense().average()).isEqualTo(Money.ofCents(9_856));
            assertThat(s.expense().yearAverage()).isEqualTo(Money.ofCents(118_272));
            assertThat(s.income().sum()).isEqualTo(Money.ofCents(1_310_000));
            assertThat(s.income().average()).isEqualTo(Money.ofCents(40_938));
            assertThat(s.fixed().sum()).isEqualTo(Money.ofCents(380_000));
            assertThat(s.variable().sum()).isEqualTo(Money.ofCents(25_900));
            assertThat(s.savingsRate()).isEqualTo(pct("69.0"));
            assertThat(s.years())
                    .extracting(SavingsRateYear::year, y -> y.expense().cents(), SavingsRateYear::current)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(2024, 50_000L, false),
                            org.assertj.core.groups.Tuple.tuple(2025, 176_000L, false),
                            org.assertj.core.groups.Tuple.tuple(2026, 179_900L, true));
            assertThat(s.expenseShares().mains())
                    .extracting(MainShare::name, MainShare::percent)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("Wohnen", pct("93.6")),
                            org.assertj.core.groups.Tuple.tuple("Freizeit", pct("3.4")),
                            org.assertj.core.groups.Tuple.tuple("Essen", pct("1.6")),
                            org.assertj.core.groups.Tuple.tuple("Alt", pct("0.7")),
                            org.assertj.core.groups.Tuple.tuple("Bildung", pct("0.6")));
            assertThat(s.expenseShares().costTypes())
                    .extracting(YearStatistics.CostTypeShare::percent)
                    .containsExactly(pct("93.6"), pct("6.4"));
            assertThat(s.incomeShares().total()).isEqualTo(Money.ofCents(1_310_000));
        }

        @Test
        void periodStatisticsOfAPastRangeAndOfTheOtherScope() {
            PeriodStatistics past = statistics.period(PRIVATE, new Period(2025, 2025));
            assertThat(past.current()).isFalse();
            assertThat(past.months()).isEqualTo(12);
            assertThat(past.expense().average()).isEqualTo(Money.ofCents(14_667));
            assertThat(past.expense().sum()).isEqualTo(Money.ofCents(176_000));

            PeriodStatistics business = statistics.period(BUSINESS, new Period(2024, 2026));
            assertThat(business.months()).isEqualTo(8); // first booking in March 2026, November running
            assertThat(business.expense().sum()).isEqualTo(Money.ofCents(7_777));
            assertThat(business.income().sum()).isEqualTo(Money.ofCents(12_345));
        }

        private PeriodReport.MainCategory periodMain(PeriodReport p, String name) {
            return p.groups().stream()
                    .flatMap(g -> g.mains().stream())
                    .filter(m -> m.name().equals(name))
                    .findFirst()
                    .orElseThrow();
        }

        private ComparisonMain main(YearStatistics y, String name) {
            return y.comparison().mains().stream()
                    .filter(m -> m.name().equals(name))
                    .findFirst()
                    .orElseThrow();
        }
    }

    /** Random data (WP-25 dataset): the statistics add up to the matrix and to their drill-downs. */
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
        void comparisonAndSharesAddUpToTheMatrix() {
            int checked = 0;
            for (int year : List.of(2024, 2025)) {
                for (ReportKind kind : ReportKind.values()) {
                    for (Scope scope : Scope.values()) {
                        YearStatistics s = statistics.year(kind, scope, year);
                        YearReport y = report.year(kind, scope, year);
                        YearReport p = report.year(kind, scope, year - 1);
                        assertThat(s.comparison().total().current())
                                .isEqualTo(y.total().year());
                        assertThat(s.comparison().total().previous())
                                .isEqualTo(p.total().year());
                        assertThat(s.monthly().current()).isEqualTo(y.total().months());
                        assertThat(s.monthly().previous()).isEqualTo(p.total().months());
                        for (ComparisonMain m : s.comparison().mains()) {
                            assertThat(m.values().current()).isEqualTo(mainOf(y, m.id()));
                            assertThat(m.values().previous()).isEqualTo(mainOf(p, m.id()));
                            assertThat(sum(report.cell(Cell.main(kind, scope, year, null, m.id()))))
                                    .isEqualTo(m.values().current());
                            for (ComparisonRow r : m.rows()) {
                                assertThat(r.values().current()).isEqualTo(rowOf(y, r.categoryId()));
                                assertThat(sum(report.cell(Cell.row(kind, scope, year - 1, null, r.categoryId()))))
                                        .isEqualTo(r.values().previous());
                                checked++;
                            }
                        }
                        for (var c : s.comparison().costTypes()) {
                            assertThat(c.values().current())
                                    .isEqualTo(sum(report.cell(Cell.costType(kind, scope, year, null, c.costType()))));
                        }
                        assertThat(Money.sum(s.shares().mains().stream()
                                        .map(MainShare::amount)
                                        .toList()))
                                .isEqualTo(s.shares().total());
                        assertThat(s.shares().total()).isEqualTo(y.total().year());
                    }
                }
            }
            assertThat(checked).isGreaterThan(50);
        }

        @Test
        void everyTrendMonthIsTheMatrixMonth() {
            for (ReportKind kind : ReportKind.values()) {
                YearReport[] years = {
                    report.year(kind, PRIVATE, 2023), report.year(kind, PRIVATE, 2024), report.year(kind, PRIVATE, 2025)
                };
                TrendStatistics all = statistics.trend(kind, PRIVATE, null, TrendRange.ALL);
                for (Month m : all.months()) {
                    Money expected =
                            m.year() <= 2025 ? years[m.year() - 2023].total().month(m.month()) : Money.ZERO;
                    assertThat(m.sum())
                            .as("%s %d-%d", kind, m.year(), m.month())
                            .isEqualTo(expected);
                }
                for (MainCategory main : years[1].groups().stream()
                        .flatMap(g -> g.mains().stream())
                        .toList()) {
                    TrendStatistics t = statistics.trend(kind, PRIVATE, main.id(), TrendRange.ALL);
                    for (Month m : t.months()) {
                        if (m.year() == 2024) {
                            assertThat(m.sum()).isEqualTo(main.subtotal().month(m.month()));
                            assertThat(sum(report.cell(Cell.main(kind, PRIVATE, 2024, m.month(), main.id()))))
                                    .isEqualTo(m.sum());
                        }
                    }
                    // shortening the range only cuts the output
                    TrendStatistics shorter = statistics.trend(kind, PRIVATE, main.id(), TrendRange.LAST_12_MONTHS);
                    assertThat(shorter.months())
                            .isEqualTo(t.months()
                                    .subList(t.months().size() - 12, t.months().size()));
                }
            }
        }

        @Test
        void periodAddsUpToTheYearsAndToItsDrillDowns() {
            Period period = new Period(2023, 2025);
            int checked = 0;
            for (ReportKind kind : ReportKind.values()) {
                for (Scope scope : Scope.values()) {
                    PeriodReport p = report.period(kind, scope, period);
                    YearReport[] years = {
                        report.year(kind, scope, 2023), report.year(kind, scope, 2024), report.year(kind, scope, 2025)
                    };
                    for (int i = 0; i < 3; i++) {
                        assertThat(p.total().years().get(i))
                                .isEqualTo(years[i].total().year());
                    }
                    assertThat(p.total().sum()).isEqualTo(Money.sum(p.total().years()));
                    for (PeriodReport.Group g : p.groups()) {
                        assertThat(g.subtotal().sum())
                                .isEqualTo(Money.sum(g.subtotal().years()));
                        for (PeriodReport.MainCategory m : g.mains()) {
                            assertThat(m.subtotal().sum())
                                    .isEqualTo(Money.sum(m.subtotal().years()));
                            for (int i = 0; i < 3; i++) {
                                assertThat(m.subtotal().years().get(i)).isEqualTo(mainOf(years[i], m.id()));
                            }
                            assertThat(sum(report.periodCell(
                                            new PeriodCell(kind, scope, period, null, null, m.id(), null))))
                                    .isEqualTo(m.subtotal().sum());
                            for (PeriodReport.Row r : m.rows()) {
                                assertThat(r.amounts().sum())
                                        .isEqualTo(Money.sum(r.amounts().years()));
                                assertThat(r.amounts().years().get(1)).isEqualTo(rowOf(years[1], r.categoryId()));
                                assertThat(sum(report.periodCell(
                                                new PeriodCell(kind, scope, period, 2024, null, null, r.categoryId()))))
                                        .isEqualTo(r.amounts().years().get(1));
                                checked++;
                            }
                        }
                    }
                    PeriodStatistics s = statistics.period(scope, period);
                    YearStatistics.Shares shares = kind == EXPENSE ? s.expenseShares() : s.incomeShares();
                    assertThat(shares.total()).isEqualTo(p.total().sum());
                    assertThat(Money.sum(shares.mains().stream()
                                    .map(MainShare::amount)
                                    .toList()))
                            .isEqualTo(shares.total());
                    PeriodStatistics.Figure figure = kind == EXPENSE ? s.expense() : s.income();
                    assertThat(figure.sum()).isEqualTo(p.total().sum());
                    for (int i = 0; i < 3; i++) {
                        SavingsRateYear y = s.years().get(i);
                        assertThat(kind == EXPENSE ? y.expense() : y.income())
                                .isEqualTo(years[i].total().year());
                    }
                }
            }
            assertThat(checked).isGreaterThan(30);
        }

        private Money mainOf(YearReport y, long id) {
            return y.groups().stream()
                    .flatMap(g -> g.mains().stream())
                    .filter(m -> m.id() == id)
                    .map(m -> m.subtotal().year())
                    .findFirst()
                    .orElse(Money.ZERO);
        }

        private Money rowOf(YearReport y, long categoryId) {
            return y.groups().stream()
                    .map(Group::mains)
                    .flatMap(List::stream)
                    .flatMap(m -> m.rows().stream())
                    .filter(r -> r.categoryId() == categoryId)
                    .map(Row::amounts)
                    .map(Amounts::year)
                    .findFirst()
                    .orElse(Money.ZERO);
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

    private static void assertChange(Change change, long current, long previous, String percent) {
        assertThat(change.current()).as("current").isEqualTo(Money.ofCents(current));
        assertThat(change.previous()).as("previous").isEqualTo(Money.ofCents(previous));
        assertThat(change.change()).as("change").isEqualTo(Money.ofCents(current - previous));
        assertThat(change.changePercent()).as("percent").isEqualTo(percent == null ? null : pct(percent));
    }

    private static BigDecimal pct(String value) {
        return new BigDecimal(value);
    }

    private static List<Money> cents(long... values) {
        return LongStream.of(values).mapToObj(Money::ofCents).toList();
    }

    private static Month month(int year, int month, long sum, Integer moving, boolean current) {
        return new Month(year, month, Money.ofCents(sum), moving == null ? null : Money.ofCents(moving), current);
    }

    private static Money sum(List<BookingLine> lines) {
        return Money.sum(lines.stream().map(BookingLine::amount).toList());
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

    private void expense(String date, long cents, long account, long category) {
        book("expense", date, cents, account, category);
    }

    private void income(String date, long cents, long account, long category) {
        book("income", date, cents, account, category);
    }

    /** Transfers go to the same account's scope; corrections increase. Only income/expense take a category. */
    private void book(String kind, String date, long cents, long account, Long category) {
        switch (kind) {
            case "transfer" -> {
                long other = account("Tagesgeld " + date, "private");
                dsl.execute(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)"
                                + " VALUES ('transfer', ?, ?, ?, ?)",
                        LocalDate.parse(date),
                        cents,
                        account,
                        other);
            }
            case "correction" ->
                dsl.execute(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, direction)"
                                + " VALUES ('correction', ?, ?, ?, 'increase')",
                        LocalDate.parse(date),
                        cents,
                        account);
            default ->
                dsl.execute(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, category_id) VALUES (?, ?, ?, ?, ?)",
                        kind,
                        LocalDate.parse(date),
                        cents,
                        account,
                        category);
        }
    }
}
