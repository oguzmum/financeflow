package financeflow.planning.web;

import static financeflow.ledger.schema.Tables.FINANCING_EXTRA_PAYMENT;
import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.BookingGenerator;
import financeflow.planning.TestClock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code /repayment-plans} and {@code /repayment-settings} (WP-57, ADR-0015) against the contract. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class RepaymentPlansApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long reserve;
    private long depot;
    private long kredit;
    private long car;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-25"));
        giro = account("Girokonto", "checking", "private");
        reserve = account("Notgroschen", "savings", "private");
        depot = account("Depot", "brokerage", "private");
        kredit = expenseCategory("Kredit", "fixed");
        transfer("Rücklage", reserve, 40_000);
        transfer("ETF", depot, 10_000);
        car = financing("Auto", "2026-12-01", "2028-11-01", 25_000);
    }

    @Test
    void suggestsFromStandingOrdersAndRemembersTheAssumptions() throws Exception {
        get("/api/repayment-settings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings").doesNotExist())
                .andExpect(jsonPath("$.suggestion.mainAccountId").value((int) giro))
                .andExpect(jsonPath("$.suggestion.monthlyAmount").value(40_000))
                .andExpect(jsonPath("$.suggestion.reserveAccountId").value((int) reserve))
                .andExpect(jsonPath("$.suggestion.depotAccountId").value((int) depot))
                .andExpect(jsonPath("$.suggestion.spendingAccountId").doesNotExist());

        put("/api/repayment-settings", settings()).andExpect(status().isOk());
        put("/api/repayment-settings", settings().replace("\"returnPermille\": 50", "\"returnPermille\": 70"))
                .andExpect(jsonPath("$.settings.returnPermille").value(70))
                .andExpect(jsonPath("$.settings.firstMonth").value("2027-01"));

        long pocketMoney = account("Taschengeld", "checking", "private");
        put("/api/repayment-settings", settings().replace("{", "{\"spendingAccountId\": " + pocketMoney + ","))
                .andExpect(jsonPath("$.settings.spendingAccountId").value((int) pocketMoney));
        assertProblem(
                put("/api/repayment-settings", settings().replace("{", "{\"spendingAccountId\": " + giro + ",")),
                422,
                "FINANCING_INVALID");

        assertProblem(
                put("/api/repayment-settings", settings().replace("\"loanMonths\": 48", "\"loanMonths\": 0")),
                400,
                "VALIDATION");
        assertProblem(
                put(
                        "/api/repayment-settings",
                        settings().replace("\"depotAccountId\": " + depot, "\"depotAccountId\": " + reserve)),
                422,
                "FINANCING_INVALID");
    }

    @Test
    void comparesWithoutSavingAndReplacesTheTransfer() throws Exception {
        financing("Einmal", "2027-06-01", "2027-06-01", 0);
        post("/api/repayment-plans/" + car + "/comparison", comparison("2027-02-10", 50_000))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.horizon").value("2032-11-30"))
                .andExpect(jsonPath("$.scenarios[*].kind").value(contains("finance", "save", "once", "yearly")))
                .andExpect(jsonPath("$.scenarios[?(@.differenceToBest == 0)]").isNotEmpty())
                // from next month on: the 400 € go to the reserve once, not twice; the ETF transfer stays
                .andExpect(jsonPath("$.scenarios[0].phases[0].from").value("2026-12-01"))
                .andExpect(jsonPath("$.scenarios[0].phases[0].transfers", hasSize(2)))
                .andExpect(
                        jsonPath("$.scenarios[0].phases[0].transfers[0].amount").value(40_000))
                .andExpect(
                        jsonPath("$.scenarios[0].phases[0].transfers[1].amount").value(10_000))
                .andExpect(jsonPath("$.transfersToday", hasSize(2)))
                .andExpect(jsonPath("$.scenarios[0].phases[0].transfers[0].purpose")
                        .value("reserve"))
                .andExpect(jsonPath("$.scenarios[0].oneOffs", hasSize(1)))
                .andExpect(jsonPath("$.scenarios[0].oneOffs[0].name").value("Einmal"))
                .andExpect(jsonPath("$.accountIds", hasSize(3)))
                .andExpect(jsonPath("$.scenarios[0].course[0].balances", hasSize(3)))
                .andExpect(jsonPath("$.mainMonthly").isNumber());
        get("/api/repayment-plans").andExpect(jsonPath("$", hasSize(0)));
        assertThat(extraDates()).isEmpty();

        assertProblem(
                post("/api/repayment-plans/" + car + "/comparison", comparison("2026-11-25", 0)),
                422,
                "FINANCING_INVALID");
        assertProblem(
                post("/api/repayment-plans/999/comparison", comparison("2027-02-10", 0)), 404, "FINANCING_NOT_FOUND");
    }

    @Test
    void aSavedPlanOwnsItsExtraPayments() throws Exception {
        post("/api/financings/" + car + "/extra-payments", """
                {"dueDate": "2027-05-05", "amount": 1000}""").andExpect(status().isOk());

        put("/api/repayment-plans/" + car, plan("yearly", "2027-02-10", 50_000))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scenario").value("yearly"));
        assertThat(extraDates()).containsExactly(parse("2027-02-10"), parse("2027-05-05"), parse("2028-02-10"));
        get("/api/repayment-plans").andExpect(jsonPath("$[0].choice.onceAmount").value(100_000));
        get("/api/repayment-settings")
                .andExpect(jsonPath("$.settings.monthlyAmount").value(40_000));

        // the plan's own payments don't count as "without a plan", so comparing again gives the same result
        String before = body(post("/api/repayment-plans/" + car + "/comparison", comparison("2027-02-10", 50_000)));
        assertThat(before).contains("\"horizon\":\"2032-11-30\"");

        assertProblem(delete("/api/financings/" + car + "/extra-payments/2027-02-10"), 422, "FINANCING_INVALID");
        assertProblem(post("/api/financings/" + car + "/extra-payments", """
                {"dueDate": "2027-02-10", "amount": 1000}"""), 422, "FINANCING_INVALID");
        assertProblem(put("/api/repayment-plans/" + car, plan("once", "2027-05-05", 0)), 422, "FINANCING_INVALID");

        put("/api/repayment-plans/" + car, plan("once", "2027-03-10", 0)).andExpect(status().isOk());
        assertThat(extraDates()).containsExactly(parse("2027-03-10"), parse("2027-05-05"));

        delete("/api/repayment-plans/" + car).andExpect(status().isNoContent());
        assertThat(extraDates()).containsExactly(parse("2027-05-05"));
        get("/api/repayment-plans").andExpect(jsonPath("$", hasSize(0)));
        delete("/api/repayment-plans/" + car).andExpect(status().isNoContent());
        assertProblem(delete("/api/repayment-plans/999"), 404, "FINANCING_NOT_FOUND");
    }

    @Test
    void whatHappenedStaysWhenThePlanChangesOrGoes() throws Exception {
        put("/api/repayment-plans/" + car, plan("yearly", "2027-02-10", 50_000)).andExpect(status().isOk());
        clock.setToday(parse("2027-03-15"));
        generator.run();

        // same one-off in the past, another yearly amount
        put("/api/repayment-plans/" + car, plan("yearly", "2027-02-10", 60_000)).andExpect(status().isOk());
        assertThat(extraDates()).containsExactly(parse("2027-02-10"), parse("2028-02-10"));

        delete("/api/repayment-plans/" + car).andExpect(status().isNoContent());
        get("/api/financings/" + car)
                .andExpect(jsonPath("$.extraPayments", hasSize(1)))
                .andExpect(jsonPath("$.extraPayments[0].status").value("booked"))
                .andExpect(jsonPath("$.extraPayments[0].fromPlan").value(false));
    }

    @Test
    void deletingTheFinancingDeletesItsPlan() throws Exception {
        put("/api/repayment-plans/" + car, plan("save", "2027-02-10", 0)).andExpect(status().isOk());
        assertThat(extraDates()).isEmpty();
        delete("/api/financings/" + car).andExpect(status().isNoContent());
        get("/api/repayment-plans").andExpect(jsonPath("$", hasSize(0)));
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private String comparison(String date, long yearly) {
        return """
                {"settings": %s, "choice": %s}""".formatted(settings(), choice(date, yearly));
    }

    private String plan(String scenario, String date, long yearly) {
        return """
                {"scenario": "%s", "settings": %s, "choice": %s}""".formatted(scenario, settings(), choice(date, yearly));
    }

    private String choice(String date, long yearly) {
        return """
                {"sourceAccountId": %d, "onceAmount": 100000, "onceDate": "%s", "yearlyAmount": %d}""".formatted(depot, date, yearly);
    }

    private String settings() {
        return """
                {"mainAccountId": %d, "monthlyAmount": 40000, "firstAccountId": %d, "firstMonth": "2027-01",
                 "reserveAccountId": %d, "reserveTarget": 100000, "savingsAccountId": %d, "depotAccountId": %d,
                 "savingsShare": 10000, "livingCosts": 0, "returnPermille": 50, "gainsTaxPermille": 185,
                 "savingsPermille": 20, "feePermille": 10, "loanPermille": 60, "loanMonths": 48}""".formatted(giro, reserve, reserve, reserve, depot);
    }

    private void transfer(String name, long to, long amount) throws Exception {
        post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "%s", "kind": "transfer", "accountId": %d, "toAccountId": %d, "interval": "monthly",
                 "anchorDate": "2026-12-01", "amount": %d}""".formatted(name, giro, to, amount))
                .andExpect(status().isCreated());
    }

    private long financing(String name, String first, String last, long installment) throws Exception {
        return id(post("/api/financings", UUID.randomUUID(), """
                {"name": "%s", "accountId": %d, "categoryId": %d, "principal": 1000000, "interestRate": %s,
                 "installment": %d, "firstDueDate": "%s", "lastDueDate": "%s"}""".formatted(
                                name, giro, kredit, installment == 0 ? "0" : "4.99", installment, first, last))
                .andExpect(status().isCreated()));
    }

    private List<LocalDate> extraDates() {
        return dsl.select(FINANCING_EXTRA_PAYMENT.DUE_DATE)
                .from(FINANCING_EXTRA_PAYMENT)
                .orderBy(FINANCING_EXTRA_PAYMENT.DUE_DATE)
                .fetch(FINANCING_EXTRA_PAYMENT.DUE_DATE);
    }
}
