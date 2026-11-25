package financeflow.planning.web;

import static java.time.LocalDate.parse;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.TestClock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code /savings-plan} (WP-46) against the contract. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class SavingsPlanApiIT extends ApiTestSupport {

    private static final String THREE_ETFS = """
            {"etfs": [
              {"name": "Welt-ETF", "isin": "IE00B4L5Y983", "status": "held", "targetPermille": 700, "note": "thesaurierend"},
              {"name": "Schwellenländer-ETF", "status": "held", "targetPermille": 175},
              {"name": "Small-Cap-ETF", "status": "planned", "targetPermille": 125}
            ]}""";

    @Autowired
    private TestClock clock;

    private long giro;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-05-10"));
        giro = account("Girokonto", "checking", "private");
    }

    @Test
    void emptyPlanWithoutDepot() throws Exception {
        get("/api/savings-plan")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.etfs", hasSize(0)))
                .andExpect(jsonPath("$.sumPermille").value(0))
                .andExpect(jsonPath("$.savingsRateDefault").doesNotExist())
                .andExpect(jsonPath("$.savingsRateSources", hasSize(0)))
                .andExpect(jsonPath("$.ignoredNonMonthlyOrders").value(0))
                .andExpect(jsonPath("$.startCapitalDefault").value(0));
    }

    @Test
    void defaultsComeFromStandingOrdersAndTheBookedDepotBalance() throws Exception {
        long depot = account("Depot", "brokerage", "private");
        long businessDepot = account("Firmendepot", "brokerage", "business");
        long closedDepot = account("Altdepot", "brokerage", "private");
        long business = account("Geschäftskonto", "checking", "business");
        transfer("2026-05-01", 1_840_000, giro, depot);
        transfer("2026-05-01", 500_000, business, businessDepot);
        transferOrder("Sparplan", giro, depot, "monthly", "2026-01-15", 40_000);
        transferOrder("Extra", giro, depot, "monthly", "2026-02-01", 10_000);
        transferOrder("Bonus", giro, depot, "yearly", "2026-12-01", 100_000);
        transferOrder("Firma", business, businessDepot, "monthly", "2026-01-01", 30_000);
        long old = transferOrder("Alt", giro, closedDepot, "monthly", "2026-01-01", 20_000);
        post("/api/standing-orders/" + old + "/end", """
                {"endDate": "2026-04-01"}""").andExpect(status().isOk());
        put("/api/accounts/" + closedDepot + "/closure", """
                {"closedOn": "2026-04-30"}""").andExpect(status().isOk());

        get("/api/savings-plan")
                .andExpect(jsonPath("$.savingsRateDefault").value(50_000))
                .andExpect(jsonPath("$.savingsRateSources[*].name").value(contains("Extra", "Sparplan")))
                .andExpect(jsonPath("$.ignoredNonMonthlyOrders").value(1))
                .andExpect(jsonPath("$.startCapitalDefault").value(1_840_000));
    }

    @Test
    void replaceAllocateAndKeepIds() throws Exception {
        String saved = body(put("/api/savings-plan", THREE_ETFS)
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.etfs[*].name").value(contains("Welt-ETF", "Schwellenländer-ETF", "Small-Cap-ETF")))
                .andExpect(jsonPath("$.etfs[0].isin").value("IE00B4L5Y983"))
                .andExpect(jsonPath("$.etfs[0].note").value("thesaurierend"))
                .andExpect(jsonPath("$.etfs[2].status").value("planned"))
                .andExpect(jsonPath("$.etfs[1].isin").doesNotExist())
                .andExpect(jsonPath("$.sumPermille").value(1000)));
        int welt = JsonPath.read(saved, "$.etfs[0].id");
        int em = JsonPath.read(saved, "$.etfs[1].id");

        get("/api/savings-plan/allocation?rate=50000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].amount").value(contains(35_000, 8_800, 6_200)))
                .andExpect(jsonPath("$.items[0].etfId").value(welt))
                .andExpect(jsonPath("$.sum").value(50_000));

        // reorder, swap names, drop one, add one: ids of kept ETFs stay
        put("/api/savings-plan", """
                {"etfs": [
                  {"id": %d, "name": "Welt-ETF", "status": "held", "targetPermille": 300},
                  {"id": %d, "name": "Small-Cap-ETF", "status": "held", "targetPermille": 700},
                  {"name": "Dividenden-ETF", "status": "held", "targetPermille": 0}
                ]}""".formatted(em, welt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.etfs[*].id").value(contains(em, welt, 4)))
                .andExpect(jsonPath("$.etfs[*].name").value(contains("Welt-ETF", "Small-Cap-ETF", "Dividenden-ETF")));

        get("/api/savings-plan/allocation?rate=10050")
                .andExpect(jsonPath("$.items[*].amount").value(contains(3_000, 7_050, 0)));
    }

    @Test
    void invalidListIsRejectedAndNothingIsSaved() throws Exception {
        put("/api/savings-plan", THREE_ETFS).andExpect(status().isOk());

        assertProblem(put("/api/savings-plan", THREE_ETFS.replace("125", "124")), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("etfs"))
                .andExpect(jsonPath("$.errors[0].message").value("Die Anteile ergeben 99,9 %, es fehlen noch 0,1 %."));
        assertProblem(put("/api/savings-plan", THREE_ETFS.replace("125", "126")), 400, "VALIDATION");
        assertProblem(put("/api/savings-plan", THREE_ETFS.replace("IE00B4L5Y983", "IE00B4L5Y984")), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("etfs[0].isin"));
        assertProblem(put("/api/savings-plan", THREE_ETFS.replace("Small-Cap-ETF", "WELT-etf")), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("etfs[2].name"));
        assertProblem(put("/api/savings-plan", THREE_ETFS.replace("700", "1700")), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("etfs[0].targetPermille"));

        get("/api/savings-plan").andExpect(jsonPath("$.etfs[*].targetPermille").value(contains(700, 175, 125)));

        put("/api/savings-plan", """
                {"etfs": []}""").andExpect(status().isOk()).andExpect(jsonPath("$.etfs", hasSize(0)));
        assertProblem(get("/api/savings-plan/allocation?rate=50000"), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/allocation?rate=0"), 400, "VALIDATION");
    }

    @Test
    void compoundInterest() throws Exception {
        get("/api/savings-plan/compound?start=1840000&return=70&rates=50000,75000")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results", hasSize(2)))
                .andExpect(jsonPath("$.results[0].rate").value(50_000))
                .andExpect(jsonPath("$.results[0].horizons[*].years").value(contains(3, 5, 10, 15, 30, 40)))
                .andExpect(jsonPath("$.results[0].horizons[0].endValue").value(4_244_150))
                .andExpect(jsonPath("$.results[0].horizons[0].paidIn").value(3_640_000))
                .andExpect(jsonPath("$.results[0].horizons[0].gain").value(604_150))
                .andExpect(jsonPath("$.results[1].yearly", hasSize(41)))
                .andExpect(jsonPath("$.results[1].yearly[0].endValue").value(1_840_000));

        get("/api/savings-plan/compound?start=0&return=0&rates=0").andExpect(status().isOk());
        assertProblem(get("/api/savings-plan/compound?start=0&return=70&rates=1,2,3,4,5"), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/compound?start=0&return=70&rates="), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/compound?start=0&return=70&rates=-1"), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/compound?start=-1&return=70&rates=1"), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/compound?start=0&return=201&rates=1"), 400, "VALIDATION");
        assertProblem(get("/api/savings-plan/compound?start=0&return=-101&rates=1"), 400, "VALIDATION");
    }

    private long transferOrder(String name, long from, long to, String interval, String anchor, long cents)
            throws Exception {
        return id(
                post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "%s", "kind": "transfer", "accountId": %d, "toAccountId": %d, "interval": "%s",
                 "anchorDate": "%s", "amount": %d}""".formatted(name, from, to, interval, anchor, cents))
                        .andExpect(status().isCreated()));
    }
}
