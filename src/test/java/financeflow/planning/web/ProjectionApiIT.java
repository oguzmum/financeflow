package financeflow.planning.web;

import static java.time.LocalDate.parse;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.BookingGenerator;
import financeflow.planning.TestClock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code GET /projection} (WP-41, FR-PRJ-1): the projection per account and for the sums, against the contract. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class ProjectionApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long wohnen;
    private long essen;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-18"));
        giro = account("Girokonto", "checking", "private");
        wohnen = expenseCategory("Wohnen", "fixed");
        essen = expenseCategory("Essen", "variable");
        gehalt = incomeCategory("Gehalt");
    }

    private long order(String json) throws Exception {
        return id(post("/api/standing-orders", UUID.randomUUID(), json).andExpect(status().isCreated()));
    }

    private long rent(long accountId, String anchor, long cents) throws Exception {
        return order("""
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "%s", "amount": %d}""".formatted(accountId, wohnen, anchor, cents));
    }

    private long monthlyTransfer(String name, long from, long to, String anchor, long cents) throws Exception {
        return order("""
                {"name": "%s", "kind": "transfer", "accountId": %d, "toAccountId": %d, "interval": "monthly",
                 "anchorDate": "%s", "amount": %d}""".formatted(name, from, to, anchor, cents));
    }

    @Test
    void singleAccountWithDueDatesAmountChangeSkipAndFutureBooking() throws Exception {
        income("2026-11-01", 100_000, giro, gehalt);
        long rent = rent(giro, "2027-01-31", 50_000);
        post("/api/standing-orders/" + rent + "/amounts", UUID.randomUUID(), """
                {"validFrom": "2027-03-01", "amount": 60000}""")
                .andExpect(status().isCreated());
        put("/api/standing-orders/" + rent + "/occurrences/2027-02-28/skip", "").andExpect(status().isOk());
        expense("2026-12-10", 20_000, giro, essen, "Geschenke"); // captured already, dated in the future

        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.account.name").value("Girokonto"))
                .andExpect(jsonPath("$.group").doesNotExist())
                .andExpect(jsonPath("$.horizon").value(6))
                .andExpect(jsonPath("$.startDate").value("2026-11-18"))
                .andExpect(jsonPath("$.startBalance").value(100_000))
                .andExpect(jsonPath("$.endDate").value("2027-04-30"))
                .andExpect(jsonPath("$.months[*].month").value(contains(11, 12, 1, 2, 3, 4)))
                .andExpect(jsonPath("$.months[0].from").value("2026-11-19"))
                .andExpect(jsonPath("$.months[0].lowestDate").value("2026-11-19"))
                .andExpect(jsonPath("$.months[1].outflows").value(-20_000))
                .andExpect(jsonPath("$.months[1].lowestDate").value("2026-12-10"))
                // month end, 31.01. → 28.02. (skipped) → 31.03. → 30.04., amount 600 € from March
                .andExpect(jsonPath("$.months[*].outflows").value(contains(0, -20_000, -50_000, 0, -60_000, -60_000)))
                .andExpect(jsonPath("$.months[*].endBalance")
                        .value(contains(100_000, 80_000, 30_000, 30_000, -30_000, -90_000)))
                .andExpect(jsonPath("$.months[2].lowestDate").value("2027-01-31"))
                .andExpect(jsonPath("$.months[3].lowestDate").value("2027-02-01"))
                .andExpect(jsonPath("$.endBalance").value(-90_000))
                .andExpect(jsonPath("$.lowest.balance").value(-90_000))
                .andExpect(jsonPath("$.lowest.date").value("2027-04-30"))
                .andExpect(jsonPath("$.standingOrders").value(1))
                .andExpect(jsonPath("$.futureBookings").value(1))
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                .andExpect(jsonPath("$.onlyBrokerage").value(false))
                .andExpect(jsonPath("$.variable.included").value(false));

        // leap year: the 31st becomes the 29.02.2028
        get("/api/projection?account=%d&months=24&variable=false".formatted(giro))
                .andExpect(jsonPath("$.months", hasSize(24)))
                .andExpect(jsonPath("$.endDate").value("2028-10-31"))
                .andExpect(jsonPath("$.months[15].year").value(2028))
                .andExpect(jsonPath("$.months[15].month").value(2))
                .andExpect(jsonPath("$.months[15].outflows").value(-60_000))
                .andExpect(jsonPath("$.months[15].lowestDate").value("2028-02-29"));
        // default horizon: 12 months
        get("/api/projection?account=" + giro).andExpect(jsonPath("$.months", hasSize(12)));
    }

    @Test
    void aTransferCountsOnBothSidesAndTheLowestBalanceShowsTheDip() throws Exception {
        long notgroschen = subAccount("Notgroschen", giro);
        income("2026-11-01", 100_000, giro, gehalt);
        monthlyTransfer("Notgroschen", giro, notgroschen, "2026-12-01", 30_000);
        order("""
                {"name": "Gehalt", "kind": "income", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-12-28", "amount": 50000}""".formatted(giro, gehalt));

        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(jsonPath("$.months[1].inflows").value(50_000))
                .andExpect(jsonPath("$.months[1].outflows").value(-30_000))
                .andExpect(jsonPath("$.months[1].lowestBalance").value(70_000))
                .andExpect(jsonPath("$.months[1].lowestDate").value("2026-12-01"))
                .andExpect(jsonPath("$.months[1].endBalance").value(120_000))
                .andExpect(jsonPath("$.standingOrders").value(2));
        get("/api/projection?account=%d&months=6&variable=false".formatted(notgroschen))
                .andExpect(jsonPath("$.startBalance").value(0))
                .andExpect(jsonPath("$.months[1].inflows").value(30_000))
                .andExpect(jsonPath("$.months[1].endBalance").value(30_000))
                .andExpect(jsonPath("$.endBalance").value(150_000))
                .andExpect(jsonPath("$.standingOrders").value(1));
        // in the sum the transfer cancels out
        get("/api/projection?group=total&months=6&variable=false")
                .andExpect(jsonPath("$.group").value("total"))
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.months[1].inflows").value(50_000))
                .andExpect(jsonPath("$.months[1].outflows").value(0))
                .andExpect(jsonPath("$.months[1].endBalance").value(150_000))
                .andExpect(jsonPath("$.accounts[*].account.name").value(contains("Girokonto", "Notgroschen")))
                .andExpect(jsonPath("$.accounts[1].parentId").value(giro))
                .andExpect(jsonPath("$.accounts[1].endBalance").value(150_000));
    }

    @Test
    void anUnbookedPastOccurrenceIsAWarningAndDoesNotCount() throws Exception {
        income("2026-11-01", 100_000, giro, gehalt);
        long rent = rent(giro, "2026-12-01", 50_000);
        patch("/api/categories/" + wohnen, """
                {"archived": true}""").andExpect(status().isOk());
        clock.setToday(parse("2026-12-05"));
        generator.run();

        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].standingOrderId").value(rent))
                .andExpect(jsonPath("$.warnings[0].name").value("Miete"))
                .andExpect(jsonPath("$.warnings[0].dueDate").value("2026-12-01"))
                .andExpect(jsonPath("$.warnings[0].amount").value(50_000))
                .andExpect(jsonPath("$.warnings[0].message").value("Die Kategorie „Wohnen“ ist archiviert."))
                .andExpect(jsonPath("$.startBalance").value(100_000))
                .andExpect(jsonPath("$.months[0].from").value("2026-12-06"))
                .andExpect(jsonPath("$.months[0].endBalance").value(100_000))
                // the next one is still planned and counts
                .andExpect(jsonPath("$.months[1].outflows").value(-50_000));
    }

    @Test
    void variableSpendingIsTheAverageOfTheBookingsWithoutStandingOrder() throws Exception {
        long notgroschen = subAccount("Notgroschen", giro);
        long bargeld = account("Bargeld", "cash", "private");
        // a booking produced by a standing order in June doesn't count
        clock.setToday(parse("2026-06-01"));
        order("""
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "endDate": "2026-06-30", "amount": 80000}""".formatted(giro, wohnen));
        clock.setToday(parse("2026-11-18"));
        expense("2026-05-10", 60_000, giro, essen, "Einkauf");
        expense("2026-08-10", 30_000, giro, essen, "Einkauf");
        income("2026-09-01", 15_000, giro, gehalt);
        transfer("2026-06-02", 100_000, giro, notgroschen); // transfers don't count
        expense("2026-04-30", 99_999, giro, essen, "vor dem Zeitraum");
        expense("2026-11-05", 99_999, giro, essen, "laufender Monat");
        expense("2026-10-05", 10_000, bargeld, essen, "Bäcker");

        get("/api/projection?account=%d&months=6".formatted(giro))
                .andExpect(jsonPath("$.variable.included").value(true))
                .andExpect(jsonPath("$.variable.monthly").value(-12_500)) // (−600 − 300 + 150) / 6
                .andExpect(jsonPath("$.variable.months").value(6))
                .andExpect(jsonPath("$.variable.basisFrom").value("2026-05-01"))
                .andExpect(jsonPath("$.variable.basisTo").value("2026-10-31"))
                .andExpect(jsonPath("$.variable.accounts[0].account.name").value("Girokonto"))
                // spread over the days: the 12 remaining days of November, then whole months
                .andExpect(jsonPath("$.months[0].outflows").value(-5_004))
                .andExpect(jsonPath("$.months[1].outflows").value(-12_500));
        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(jsonPath("$.variable.included").value(false))
                .andExpect(jsonPath("$.variable.monthly").value(-12_500))
                .andExpect(jsonPath("$.months[1].outflows").value(0));
        // a younger account: fewer months
        get("/api/projection?account=%d&months=6".formatted(bargeld))
                .andExpect(jsonPath("$.variable.monthly").value(-10_000))
                .andExpect(jsonPath("$.variable.months").value(1))
                .andExpect(jsonPath("$.variable.basisFrom").value("2026-10-01"));
        // only a transfer: nothing variable
        get("/api/projection?account=%d&months=6".formatted(notgroschen))
                .andExpect(jsonPath("$.variable.monthly").value(0))
                .andExpect(jsonPath("$.variable.accounts", hasSize(0)));
        // the sum adds the accounts' averages
        get("/api/projection?group=total&months=6")
                .andExpect(jsonPath("$.variable.monthly").value(-22_500))
                .andExpect(jsonPath("$.variable.accounts", hasSize(2)));
    }

    @Test
    void sumsSplitIntoLiquidAndBrokerageAndKeepScopesApart() throws Exception {
        long depot = account("Depot", "brokerage", "private");
        long firma = account("Firmenkonto", "checking", "business");
        income("2026-11-01", 500_000, giro, gehalt);
        transfer("2026-11-02", 100_000, giro, depot);
        income("2026-11-01", 200_000, firma, gehalt);
        monthlyTransfer("ETF-Sparplan", giro, depot, "2026-12-01", 30_000);
        rent(firma, "2026-12-15", 10_000);

        get("/api/projection?group=total&scope=private&months=6&variable=false")
                .andExpect(jsonPath("$.startBalance").value(500_000))
                .andExpect(jsonPath("$.accounts[*].account.name").value(contains("Girokonto", "Depot")))
                .andExpect(jsonPath("$.months[1].inflows").value(0))
                .andExpect(jsonPath("$.months[1].outflows").value(0))
                .andExpect(jsonPath("$.months[1].endBalance").value(500_000))
                .andExpect(jsonPath("$.months[1].liquid").value(370_000))
                .andExpect(jsonPath("$.months[1].brokerage").value(130_000))
                .andExpect(jsonPath("$.months[5].liquid").value(250_000))
                .andExpect(jsonPath("$.months[5].brokerage").value(250_000))
                .andExpect(jsonPath("$.endBalance").value(500_000))
                .andExpect(jsonPath("$.onlyBrokerage").value(false));
        get("/api/projection?group=liquid&months=6&variable=false")
                .andExpect(jsonPath("$.accounts[*].account.name").value(contains("Girokonto")))
                .andExpect(jsonPath("$.months[1].outflows").value(-30_000))
                .andExpect(jsonPath("$.months[1].liquid").doesNotExist())
                .andExpect(jsonPath("$.endBalance").value(250_000));
        get("/api/projection?group=brokerage&months=6&variable=false")
                .andExpect(jsonPath("$.months[1].inflows").value(30_000))
                .andExpect(jsonPath("$.onlyBrokerage").value(true));
        get("/api/projection?group=total&scope=business&months=6&variable=false")
                .andExpect(jsonPath("$.scope").value("business"))
                .andExpect(jsonPath("$.accounts[*].account.name").value(contains("Firmenkonto")))
                .andExpect(jsonPath("$.startBalance").value(200_000))
                .andExpect(jsonPath("$.months[1].outflows").value(-10_000));
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        long old = account("Altes Konto", "savings", "private");
        put("/api/accounts/" + old + "/closure", """
                {"closedOn": "2026-11-01"}""").andExpect(status().isOk());

        assertProblem(get("/api/projection?account=" + old), 400, "VALIDATION");
        assertProblem(get("/api/projection?account=999"), 400, "VALIDATION");
        assertProblem(get("/api/projection?account=%d&group=total".formatted(giro)), 400, "VALIDATION");
        assertProblem(get("/api/projection"), 400, "VALIDATION");
        assertProblem(get("/api/projection?account=%d&months=7".formatted(giro)), 400, "VALIDATION");
        assertProblem(get("/api/projection?group=everything"), 400, "VALIDATION");
        // a closed account isn't part of a sum
        get("/api/projection?group=total")
                .andExpect(jsonPath("$.accounts[*].account.name").value(contains("Girokonto")));
    }
}
