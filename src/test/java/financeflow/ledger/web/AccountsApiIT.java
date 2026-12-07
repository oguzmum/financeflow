package financeflow.ledger.web;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code /accounts} (WP-26/27): master data, balances, closing, balance corrections. */
class AccountsApiIT extends ApiTestSupport {

    private long giro;
    private long tagesgeld;
    private long bar;
    private long food;
    private long salary;

    @BeforeEach
    void seed() throws Exception {
        giro = account("Girokonto", "checking", "private");
        tagesgeld = subAccount("Tagesgeld", giro);
        bar = account("Bargeld", "cash", "private");
        food = expenseCategory("Essen", "variable");
        salary = incomeCategory("Gehalt");
    }

    // --- list & get --------------------------------------------------------------------------------------------------

    @Test
    void listShowsTopLevelByNameEachFollowedByItsSubAccounts() throws Exception {
        long depot = account("Depot", "brokerage", "private");
        income("2026-01-01", 100_000, giro, salary);
        transfer("2026-01-02", 30_000, giro, tagesgeld);

        get("/api/accounts")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name")
                        .value(org.hamcrest.Matchers.contains("Bargeld", "Depot", "Girokonto", "Tagesgeld")))
                .andExpect(jsonPath("$[2].id").value(giro))
                .andExpect(jsonPath("$[2].balance").value(70_000))
                .andExpect(jsonPath("$[2].groupBalance").value(100_000))
                .andExpect(jsonPath("$[2].parentId").doesNotExist()) // absent, not null
                .andExpect(jsonPath("$[2].closedOn").doesNotExist())
                .andExpect(jsonPath("$[3].parentId").value(giro))
                .andExpect(jsonPath("$[3].balance").value(30_000))
                .andExpect(jsonPath("$[3].groupBalance").doesNotExist())
                .andExpect(jsonPath("$[1].id").value(depot))
                .andExpect(jsonPath("$[1].balance").value(0));
    }

    @Test
    void balancesCanBeAskedForAnyDate() throws Exception {
        income("2026-01-01", 100_000, giro, salary);
        income("2026-02-01", 100_000, giro, salary);

        get("/api/accounts?asOf=2026-01-31").andExpect(jsonPath("$[1].balance").value(100_000));
        get("/api/accounts?asOf=2025-12-31").andExpect(jsonPath("$[1].balance").value(0));
    }

    @Test
    void getReturnsOneAccount() throws Exception {
        get("/api/accounts/" + bar)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Bargeld"))
                .andExpect(jsonPath("$.kind").value("cash"))
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.balance").value(0))
                .andExpect(jsonPath("$.groupBalance").value(0));
    }

    @Test
    void unknownAccountIs404() throws Exception {
        assertProblem(get("/api/accounts/999"), 404, "ACCOUNT_NOT_FOUND")
                .andExpect(jsonPath("$.type").value("/problems/not-found"))
                .andExpect(jsonPath("$.instance").value("/api/accounts/999"));
    }

    // --- create ------------------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithTheAccount() throws Exception {
        post("/api/accounts", """
                {"name": "  Firma  ", "kind": "checking", "scope": "business"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Firma"))
                .andExpect(jsonPath("$.scope").value("business"))
                .andExpect(jsonPath("$.balance").value(0));
    }

    @Test
    void invalidInputIs400WithFieldErrors() throws Exception {
        assertProblem(post("/api/accounts", """
                {"name": "", "kind": "checking", "scope": "private"}"""), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("name")));
        assertProblem(post("/api/accounts", """
                {"name": "X", "kind": "credit", "scope": "private"}"""), 400, "VALIDATION");
        assertProblem(post("/api/accounts", "{not json"), 400, "VALIDATION");
    }

    @Test
    void ledgerRulesAre422() throws Exception {
        // a sub-account has its parent's scope; one level only; names unique ignoring case
        assertProblem(post("/api/accounts", """
                {"name": "Firma", "kind": "checking", "scope": "business", "parentId": %d}""".formatted(giro)), 422, "ACCOUNT_INVALID")
                .andExpect(jsonPath("$.type").value("/problems/rule-violation"));
        assertProblem(post("/api/accounts", """
                {"name": "Unter-Unter", "kind": "savings", "scope": "private", "parentId": %d}""".formatted(tagesgeld)), 422, "ACCOUNT_INVALID");
        assertProblem(post("/api/accounts", """
                {"name": "GIROKONTO", "kind": "checking", "scope": "private"}"""), 422, "ACCOUNT_INVALID")
                .andExpect(jsonPath("$.detail").value("Ein Konto namens „GIROKONTO“ gibt es schon."));
    }

    // --- update ------------------------------------------------------------------------------------------------------

    @Test
    void patchChangesOnlyTheFieldsSent() throws Exception {
        patch("/api/accounts/" + bar, """
                {"name": "Kasse"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Kasse"))
                .andExpect(jsonPath("$.kind").value("cash"));
    }

    @Test
    void onlyOneAccountIsTheAnnualCostsAccount() throws Exception {
        get("/api/accounts/" + giro).andExpect(jsonPath("$.annualCostsReserve").value(false));

        long reserve = id(post("/api/accounts", """
                {"name": "Rücklage", "kind": "savings", "scope": "private", "annualCostsReserve": true}"""));
        get("/api/accounts/" + reserve)
                .andExpect(jsonPath("$.annualCostsReserve").value(true));

        // marking another account takes the mark away from the first
        patch("/api/accounts/" + tagesgeld, """
                {"annualCostsReserve": true}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.annualCostsReserve").value(true));
        get("/api/accounts/" + reserve)
                .andExpect(jsonPath("$.annualCostsReserve").value(false));

        // absent keeps it, false removes it
        patch("/api/accounts/" + tagesgeld, """
                {"name": "Jährliche Kosten"}""")
                .andExpect(jsonPath("$.annualCostsReserve").value(true));
        patch("/api/accounts/" + tagesgeld, """
                {"annualCostsReserve": false}""")
                .andExpect(jsonPath("$.annualCostsReserve").value(false));

        put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-03-31"}""").andExpect(status().isOk());
        assertProblem(patch("/api/accounts/" + bar, """
                {"annualCostsReserve": true}"""), 422, "ACCOUNT_INVALID");
    }

    @Test
    void scopeChangesOnTheParentAndCascadesToSubAccounts() throws Exception {
        assertProblem(patch("/api/accounts/" + tagesgeld, """
                {"scope": "business"}"""), 422, "ACCOUNT_INVALID");

        patch("/api/accounts/" + giro, """
                {"scope": "business"}""").andExpect(jsonPath("$.scope").value("business"));
        get("/api/accounts/" + tagesgeld).andExpect(jsonPath("$.scope").value("business"));
    }

    // --- delete ------------------------------------------------------------------------------------------------------

    @Test
    void accountWithoutHistoryCanBeDeleted() throws Exception {
        delete("/api/accounts/" + bar).andExpect(status().isNoContent());
        get("/api/accounts/" + bar).andExpect(status().isNotFound());
    }

    @Test
    void accountWithBookingsOrSubAccountsIs409() throws Exception {
        expense("2026-01-05", 500, bar, food, "Kaffee");

        assertProblem(delete("/api/accounts/" + bar), 409, "ACCOUNT_IN_USE")
                .andExpect(jsonPath("$.type").value("/problems/conflict"));
        assertProblem(delete("/api/accounts/" + giro), 409, "ACCOUNT_IN_USE");
    }

    // --- closure -----------------------------------------------------------------------------------------------------

    @Test
    void closingAtZeroWorksAndIsIdempotent() throws Exception {
        put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-03-31"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closedOn").value("2026-03-31"));
        // retry: same date, no-op
        put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-03-31"}""").andExpect(status().isOk());
        assertProblem(put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-04-30"}"""), 422, "ACCOUNT_ALREADY_CLOSED");
    }

    @Test
    void closingAParentClosesItsSubAccounts() throws Exception {
        put("/api/accounts/" + giro + "/closure", """
                {"closedOn": "2026-03-31"}""").andExpect(status().isOk());

        get("/api/accounts/" + tagesgeld).andExpect(jsonPath("$.closedOn").value("2026-03-31"));
    }

    @Test
    void closingANonZeroAccountIs422() throws Exception {
        income("2026-01-01", 1_000, bar, salary);

        assertProblem(put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-03-31"}"""), 422, "ACCOUNT_BALANCE_NOT_ZERO");
    }

    // --- balance corrections -----------------------------------------------------------------------------------------

    @Test
    void balanceCorrectionBooksTheDifferenceAndIsIdempotent() throws Exception {
        expense("2026-01-05", 1_250, bar, food, "Kaffee");
        UUID key = UUID.randomUUID();
        String body = """
                {"date": "2026-01-31", "realBalance": -1000, "note": "gezählt"}""";

        long first = ((Number) com.jayway.jsonpath.JsonPath.read(
                        body(post("/api/accounts/" + bar + "/balance-corrections", key, body)
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.booking.kind").value("correction"))
                                .andExpect(jsonPath("$.booking.direction").value("increase"))
                                .andExpect(jsonPath("$.booking.amount").value(250))
                                .andExpect(jsonPath("$.booking.note").value("gezählt"))),
                        "$.booking.id"))
                .longValue();

        // retry with the same key: the same correction, not "nothing to book"
        post("/api/accounts/" + bar + "/balance-corrections", key, body)
                .andExpect(jsonPath("$.booking.id").value(first));
        get("/api/accounts/" + bar).andExpect(jsonPath("$.balance").value(-1_000));
    }

    @Test
    void matchingBalanceBooksNothing() throws Exception {
        post("/api/accounts/" + bar + "/balance-corrections", UUID.randomUUID(), """
                {"date": "2026-01-31", "realBalance": 0}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking").doesNotExist());
    }

    @Test
    void missingIdempotencyKeyIs400() throws Exception {
        assertProblem(post("/api/accounts/" + bar + "/balance-corrections", """
                {"date": "2026-01-31", "realBalance": 0}"""), 400, "VALIDATION");
    }
}
