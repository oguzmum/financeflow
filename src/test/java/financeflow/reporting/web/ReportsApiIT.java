package financeflow.reporting.web;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code /reports} (WP-26/27): year picker, year matrix, drill-down (FR-IE-1 to FR-IE-5). */
class ReportsApiIT extends ApiTestSupport {

    private long wohnen;
    private long miete;
    private long essen;
    private long gehalt;
    private long coffee;

    @BeforeEach
    void seed() throws Exception {
        long giro = account("Girokonto", "checking", "private");
        long firma = account("Firma", "checking", "business");
        wohnen = expenseCategory("Wohnen", "fixed");
        miete = subcategory("Miete", "expense", wohnen);
        essen = expenseCategory("Essen", "variable");
        gehalt = incomeCategory("Gehalt");

        expense("2025-01-01", 80_000, giro, miete, "Miete Januar");
        coffee = expense("2025-03-03", 380, giro, essen, "Kaffee");
        income("2025-01-28", 250_000, giro, gehalt);
        income("2024-12-28", 250_000, giro, gehalt);
        expense("2025-02-01", 9_999, firma, miete, "Büro");
        transfer("2025-01-05", 5_000, giro, firma); // never income or expense
    }

    @Test
    void yearsAreNewestFirstPerScope() throws Exception {
        get("/api/reports/years?scope=private").andExpect(jsonPath("$").value(contains(2025, 2024)));
        get("/api/reports/years?scope=business").andExpect(jsonPath("$").value(contains(2025)));
    }

    @Test
    void expenseReportHasGroupsMainsRowsAndTotals() throws Exception {
        get("/api/reports/expense/2025?scope=private")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.year").value(2025))
                .andExpect(jsonPath("$.kind").value("expense"))
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.groups[*].costType").value(contains("fixed", "variable")))
                .andExpect(jsonPath("$.groups[0].mains[0].name").value("Wohnen"))
                .andExpect(jsonPath("$.groups[0].mains[0].rows[0].name").value("Miete"))
                .andExpect(jsonPath("$.groups[0].mains[0].rows[0].amounts.months", hasSize(12)))
                .andExpect(jsonPath("$.groups[0].mains[0].rows[0].amounts.months[0]")
                        .value(80_000))
                .andExpect(jsonPath("$.groups[0].subtotal.year").value(80_000))
                // "(ohne Unterkategorie)": the row has the main category's ID and no name
                .andExpect(jsonPath("$.groups[1].mains[0].rows[0].categoryId").value(essen))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[0].name").doesNotExist())
                .andExpect(jsonPath("$.total.months[2]").value(380))
                .andExpect(jsonPath("$.total.year").value(80_380));
    }

    @Test
    void incomeReportHasOneGroupWithoutCostType() throws Exception {
        get("/api/reports/income/2025?scope=private")
                .andExpect(jsonPath("$.groups", hasSize(1)))
                .andExpect(jsonPath("$.groups[0].costType").doesNotExist())
                .andExpect(jsonPath("$.total.year").value(250_000));
        get("/api/reports/expense/2025?scope=business")
                .andExpect(jsonPath("$.total.year").value(9_999));
    }

    @Test
    void drillDownReturnsTheBookingsOfACell() throws Exception {
        get("/api/reports/expense/2025/bookings?scope=private&month=3&categoryId=" + essen)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(contains((int) coffee)))
                .andExpect(jsonPath("$[0].kind").value("expense"))
                .andExpect(jsonPath("$[0].account.name").value("Girokonto"))
                .andExpect(jsonPath("$[0].category.main").value("Essen"))
                .andExpect(jsonPath("$[0].category.subcategory").doesNotExist())
                .andExpect(jsonPath("$[0].note").value("Kaffee"));
        get("/api/reports/expense/2025/bookings?scope=private&costType=fixed").andExpect(jsonPath("$", hasSize(1)));
        get("/api/reports/expense/2025/bookings?scope=private&mainCategoryId=" + wohnen)
                .andExpect(jsonPath("$[0].category.subcategory").value("Miete"));
        get("/api/reports/expense/2025/bookings?scope=private").andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void invalidReportRequestsAre400() throws Exception {
        assertProblem(get("/api/reports/expense/2025?scope=family"), 400, "VALIDATION");
        assertProblem(get("/api/reports/expense/2025"), 400, "VALIDATION"); // scope is required
        assertProblem(get("/api/reports/transfer/2025?scope=private"), 400, "VALIDATION");
        assertProblem(get("/api/reports/expense/20250?scope=private"), 400, "VALIDATION");
        assertProblem(get("/api/reports/expense/2025/bookings?scope=private&month=13"), 400, "VALIDATION");
        assertProblem(
                get("/api/reports/expense/2025/bookings?scope=private&costType=fixed&categoryId=" + miete),
                400,
                "VALIDATION");
        assertProblem(get("/api/reports/income/2025/bookings?scope=private&costType=fixed"), 400, "VALIDATION");
    }
}
