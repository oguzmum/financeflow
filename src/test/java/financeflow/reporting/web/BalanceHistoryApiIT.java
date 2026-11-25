package financeflow.reporting.web;

import static java.time.LocalDate.parse;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.TestClock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code GET /balance-history} (WP-43, FR-OV-4): the contract's shape and its 400s. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class BalanceHistoryApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    private long giro;
    private long depot;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-18"));
        giro = account("Girokonto", "checking", "private");
        depot = account("Depot", "brokerage", "private");
        long essen = expenseCategory("Essen", "variable");
        long gehalt = incomeCategory("Gehalt");
        income("2026-09-01", 100_000, giro, gehalt);
        expense("2026-09-10", 20_000, giro, essen, "Einkauf");
        transfer("2026-10-05", 30_000, giro, depot);
        post("/api/accounts/" + giro + "/balance-corrections", UUID.randomUUID(), """
                {"date": "2026-11-02", "realBalance": 49000}""")
                .andExpect(status().isOk());
        expense("2026-11-25", 5_000, giro, essen, "Später"); // after today
    }

    @Test
    void oneAccount() throws Exception {
        get("/api/balance-history?account=%d&range=12m".formatted(giro))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.name").value("Girokonto"))
                .andExpect(jsonPath("$.group").doesNotExist())
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.range").value("12m"))
                .andExpect(jsonPath("$.today").value("2026-11-18"))
                .andExpect(jsonPath("$.openingDate").value("2026-08-31"))
                .andExpect(jsonPath("$.openingBalance").value(0))
                .andExpect(jsonPath("$.months[*].month").value(contains(9, 10, 11)))
                .andExpect(jsonPath("$.months[*].inflows").value(contains(100_000, 0, 0)))
                .andExpect(jsonPath("$.months[*].outflows").value(contains(-20_000, -30_000, 0)))
                .andExpect(jsonPath("$.months[*].corrections").value(contains(0, 0, -1_000)))
                .andExpect(jsonPath("$.months[*].endBalance").value(contains(80_000, 50_000, 49_000)))
                .andExpect(jsonPath("$.months[*].change").value(contains(80_000, -30_000, -1_000)))
                .andExpect(jsonPath("$.months[*].current").value(contains(false, false, true)))
                .andExpect(jsonPath("$.months[2].to").value("2026-11-18"))
                .andExpect(jsonPath("$.months[0].liquid").doesNotExist())
                .andExpect(jsonPath("$.hasCorrections").value(true))
                .andExpect(jsonPath("$.accounts", hasSize(1)))
                .andExpect(jsonPath("$.withoutMarketValue").value(false));
    }

    @Test
    void totalWithLiquideAndDepots() throws Exception {
        get("/api/balance-history?group=total") // defaults: private, 12m
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.group").value("total"))
                .andExpect(jsonPath("$.openingLiquid").value(0))
                .andExpect(jsonPath("$.openingBrokerage").value(0))
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.range").value("12m"))
                .andExpect(jsonPath("$.months[*].endBalance").value(contains(80_000, 80_000, 79_000)))
                .andExpect(jsonPath("$.months[*].outflows").value(contains(-20_000, 0, 0)))
                .andExpect(jsonPath("$.months[*].liquid").value(contains(80_000, 50_000, 49_000)))
                .andExpect(jsonPath("$.months[*].brokerage").value(contains(0, 30_000, 30_000)))
                .andExpect(jsonPath("$.withoutMarketValue").value(true));
        get("/api/balance-history?group=brokerage&scope=business&range=all")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months", hasSize(0)))
                .andExpect(jsonPath("$.openingDate").doesNotExist());
    }

    @Test
    void badRequests() throws Exception {
        assertProblem(get("/api/balance-history?account=999"), 400, "VALIDATION");
        assertProblem(get("/api/balance-history?account=%d&group=total".formatted(giro)), 400, "VALIDATION");
        assertProblem(get("/api/balance-history"), 400, "VALIDATION");
        get("/api/balance-history?group=total&range=3m").andExpect(status().isBadRequest());
        get("/api/balance-history?group=everything").andExpect(status().isBadRequest());
    }
}
