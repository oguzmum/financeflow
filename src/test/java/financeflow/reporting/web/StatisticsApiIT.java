package financeflow.reporting.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code /statistics} (WP-44, FR-IE-6): the contract's shape and its 400s. Past years only (real clock). */
class StatisticsApiIT extends ApiTestSupport {

    private long wohnen;
    private long miete;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        long giro = account("Girokonto", "checking", "private");
        long firma = account("Firma", "checking", "business");
        wohnen = expenseCategory("Wohnen", "fixed");
        miete = subcategory("Miete", "expense", wohnen);
        long essen = expenseCategory("Essen", "variable");
        gehalt = incomeCategory("Gehalt");

        expense("2024-01-01", 70_000, giro, miete, "Miete");
        expense("2025-01-01", 80_000, giro, miete, "Miete");
        expense("2025-03-03", 380, giro, essen, "Kaffee");
        income("2024-01-28", 200_000, giro, gehalt);
        income("2025-01-28", 250_000, giro, gehalt);
        expense("2025-02-01", 9_999, firma, miete, "Büro");
        transfer("2025-01-05", 5_000, giro, firma);
    }

    @Test
    void yearStatisticsCompareWithThePreviousYear() throws Exception {
        get("/api/statistics/year?kind=expense&scope=private&year=2025")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.year").value(2025))
                .andExpect(jsonPath("$.current").value(false))
                .andExpect(jsonPath("$.cutoff").value("2025-12-31"))
                .andExpect(jsonPath("$.hasPrevious").value(true))
                .andExpect(jsonPath("$.comparison.mains[*].name").value(contains("Wohnen", "Essen")))
                .andExpect(jsonPath("$.comparison.mains[0].costType").value("fixed"))
                .andExpect(jsonPath("$.comparison.mains[0].values.current").value(80_000))
                .andExpect(jsonPath("$.comparison.mains[0].values.previous").value(70_000))
                .andExpect(jsonPath("$.comparison.mains[0].values.change").value(10_000))
                .andExpect(
                        jsonPath("$.comparison.mains[0].values.changePercent").value(14.3))
                .andExpect(jsonPath("$.comparison.mains[0].rows[0].name").value("Miete"))
                .andExpect(
                        jsonPath("$.comparison.mains[1].values.changePercent").doesNotExist()) // "neu"
                .andExpect(jsonPath("$.comparison.mains[1].rows[0].name").doesNotExist()) // "(ohne Unterkategorie)"
                .andExpect(jsonPath("$.comparison.costTypes[*].costType").value(contains("fixed", "variable")))
                .andExpect(jsonPath("$.comparison.total.current").value(80_380))
                .andExpect(jsonPath("$.monthly.current", hasSize(12)))
                .andExpect(jsonPath("$.monthly.previous[0]").value(70_000))
                .andExpect(jsonPath("$.shares.total").value(80_380))
                .andExpect(jsonPath("$.shares.mains[0].percent").value(99.5))
                .andExpect(jsonPath("$.keyFigures.months").value(12))
                .andExpect(jsonPath("$.keyFigures.expense.average").value(6_698))
                .andExpect(jsonPath("$.keyFigures.income.sum").value(250_000))
                .andExpect(jsonPath("$.keyFigures.savingsRate").value(67.8))
                .andExpect(jsonPath("$.keyFigures.previousSavingsRate").value(65.0))
                .andExpect(jsonPath("$.keyFigures.savingsRateChange").value(2.8));
    }

    @Test
    void trendHasOneRowPerMonth() throws Exception {
        get("/api/statistics/trend?kind=expense&scope=private&category=" + wohnen + "&range=all")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryId").value(wohnen))
                .andExpect(jsonPath("$.range").value("all"))
                .andExpect(jsonPath("$.months[0].year").value(2024))
                .andExpect(jsonPath("$.months[0].month").value(1))
                .andExpect(jsonPath("$.months[0].sum").value(70_000))
                .andExpect(jsonPath("$.months[0].movingAverage").doesNotExist())
                .andExpect(jsonPath("$.months[11].movingAverage").value(5_833))
                .andExpect(jsonPath("$.years[?(@.year == 2025)].sum").value(contains(80_000)));
        get("/api/statistics/trend?kind=income&scope=private&category=all&range=12m")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryId").doesNotExist())
                .andExpect(jsonPath("$.months", hasSize(12)));
    }

    @Test
    void savingsRatePerYear() throws Exception {
        get("/api/statistics/savings-rate?scope=private")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].year").value(contains(2025, 2024)))
                .andExpect(jsonPath("$[0].income").value(250_000))
                .andExpect(jsonPath("$[0].expense").value(80_380))
                .andExpect(jsonPath("$[0].result").value(169_620))
                .andExpect(jsonPath("$[0].rate").value(67.8))
                .andExpect(jsonPath("$[0].current").value(false));
        get("/api/statistics/savings-rate?scope=business")
                .andExpect(jsonPath("$[0].rate").doesNotExist()); // no income
    }

    @Test
    void drillDownTakesTheCutoff() throws Exception {
        get("/api/reports/expense/2025/bookings?scope=private&until=2025-02-28")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));
    }

    @Test
    void periodReportHasOneColumnPerYear() throws Exception {
        get("/api/reports/expense/period?scope=private&from=2024&to=2025")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value(2024))
                .andExpect(jsonPath("$.to").value(2025))
                .andExpect(jsonPath("$.cutoff").value("2025-12-31"))
                .andExpect(jsonPath("$.years").value(contains(2024, 2025)))
                .andExpect(jsonPath("$.groups[0].costType").value("fixed"))
                .andExpect(jsonPath("$.groups[0].mains[0].name").value("Wohnen"))
                .andExpect(jsonPath("$.groups[0].mains[0].rows[0].name").value("Miete"))
                .andExpect(
                        jsonPath("$.groups[0].mains[0].rows[0].amounts.years").value(contains(70_000, 80_000)))
                .andExpect(jsonPath("$.groups[0].mains[0].subtotal.sum").value(150_000))
                .andExpect(jsonPath("$.total.years").value(contains(70_000, 80_380)))
                .andExpect(jsonPath("$.total.sum").value(150_380));
        get("/api/reports/expense/period/bookings?scope=private&from=2024&to=2025&mainCategoryId=" + wohnen)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));
        get("/api/reports/expense/period/bookings?scope=private&from=2024&to=2025&year=2025")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void periodStatisticsCoverBothKinds() throws Exception {
        get("/api/statistics/period?scope=private&from=2024&to=2025")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.current").value(false))
                .andExpect(jsonPath("$.months").value(24))
                .andExpect(jsonPath("$.expense.sum").value(150_380))
                .andExpect(jsonPath("$.expense.average").value(6_266))
                .andExpect(jsonPath("$.expense.yearAverage").value(75_192))
                .andExpect(jsonPath("$.income.sum").value(450_000))
                .andExpect(jsonPath("$.fixed.sum").value(150_000))
                .andExpect(jsonPath("$.savingsRate").value(66.6))
                .andExpect(jsonPath("$.years[*].year").value(contains(2024, 2025)))
                .andExpect(jsonPath("$.years[1].rate").value(67.8))
                .andExpect(jsonPath("$.expenseShares.mains[0].name").value("Wohnen"))
                .andExpect(jsonPath("$.incomeShares.total").value(450_000));
    }

    @Test
    void invalidPeriodsAre400() throws Exception {
        assertProblem(get("/api/reports/expense/period?scope=private&from=2025&to=2024"), 400, "VALIDATION");
        assertProblem(get("/api/reports/expense/period?scope=private&from=1900&to=2025"), 400, "VALIDATION");
        assertProblem(get("/api/reports/expense/period?scope=private&from=2024"), 400, "VALIDATION");
        assertProblem(
                get("/api/reports/expense/period/bookings?scope=private&from=2024&to=2025&year=2023"),
                400,
                "VALIDATION");
        assertProblem(
                get("/api/reports/income/period/bookings?scope=private&from=2024&to=2025&costType=fixed"),
                400,
                "VALIDATION");
        assertProblem(get("/api/statistics/period?scope=private&from=2025&to=2024"), 400, "VALIDATION");
    }

    @Test
    void invalidStatisticsRequestsAre400() throws Exception {
        assertProblem(get("/api/statistics/year?kind=expense&scope=private&year=2019"), 400, "VALIDATION");
        assertProblem(get("/api/statistics/year?kind=expense&scope=private"), 400, "VALIDATION");
        assertProblem(
                get("/api/statistics/trend?kind=expense&scope=private&category=" + gehalt + "&range=all"),
                400,
                "VALIDATION");
        assertProblem(
                get("/api/statistics/trend?kind=expense&scope=private&category=99999&range=all"), 400, "VALIDATION");
        assertProblem(
                get("/api/statistics/trend?kind=expense&scope=private&category=abc&range=all"), 400, "VALIDATION");
        assertProblem(
                get("/api/statistics/trend?kind=expense&scope=private&category=" + miete + "&range=3y"),
                400,
                "VALIDATION");
        assertProblem(get("/api/statistics/savings-rate"), 400, "VALIDATION");
    }
}
