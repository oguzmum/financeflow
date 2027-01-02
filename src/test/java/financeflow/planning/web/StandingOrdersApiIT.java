package financeflow.planning.web;

import static java.time.LocalDate.parse;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.BookingGenerator;
import financeflow.planning.TestClock;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** {@code /standing-orders} (WP-39): everything WP-40 needs, against the contract. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class StandingOrdersApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long jahreskosten;
    private long wohnen;
    private long versicherung;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-05-10"));
        giro = account("Girokonto", "checking", "private");
        jahreskosten = subAccount("Jahreskosten", giro);
        wohnen = expenseCategory("Wohnen", "fixed");
        versicherung = subcategory("Haftpflicht", "expense", expenseCategory("Versicherungen", "fixed"));
        gehalt = incomeCategory("Gehalt");
    }

    @Test
    void createReturnsTheOrderWithItsOccurrences() throws Exception {
        post("/api/standing-orders", UUID.randomUUID(), """
                {"name": " Miete ", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-01-31", "amount": 80000, "note": "Wohnung Lindenstraße"}""".formatted(giro, wohnen))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Miete"))
                .andExpect(jsonPath("$.kind").value("expense"))
                .andExpect(jsonPath("$.account.name").value("Girokonto"))
                .andExpect(jsonPath("$.category.main").value("Wohnen"))
                .andExpect(jsonPath("$.toAccount").doesNotExist())
                .andExpect(jsonPath("$.interval").value("monthly"))
                .andExpect(jsonPath("$.bookFrom").value("2026-05-10"))
                .andExpect(jsonPath("$.endDate").doesNotExist())
                .andExpect(jsonPath("$.ended").value(false))
                .andExpect(jsonPath("$.currentAmount").value(80000))
                .andExpect(jsonPath("$.note").value("Wohnung Lindenstraße"))
                .andExpect(jsonPath("$.amounts[0].validFrom").value("2026-01-31"))
                .andExpect(jsonPath("$.upcoming[*].dueDate").value(contains("2026-05-31", "2026-06-30", "2026-07-31")))
                .andExpect(jsonPath("$.upcoming[0].status").value("planned"))
                .andExpect(jsonPath("$.recent[*].dueDate")
                        .value(contains("2026-04-30", "2026-03-31", "2026-02-28", "2026-01-31")))
                .andExpect(jsonPath("$.recent[0].status").value("not_booked"));
    }

    @Test
    void createIsIdempotentPerKey() throws Exception {
        UUID key = UUID.randomUUID();
        String body = """
                {"name": "Gehalt", "kind": "income", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-05-28", "amount": 300000}""".formatted(giro, gehalt);

        long first = id(post("/api/standing-orders", key, body).andExpect(status().isCreated()));
        post("/api/standing-orders", key, body).andExpect(jsonPath("$.id").value(first));
        get("/api/standing-orders").andExpect(jsonPath("$", hasSize(1)));

        assertProblem(post("/api/standing-orders", key, body.replace("300000", "1")), 409, "CAPTURE_KEY_REUSED");
    }

    @Test
    void invalidOrdersAreRejectedWithTheirRule() throws Exception {
        assertProblem(
                post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Sparen", "kind": "transfer", "accountId": %d, "toAccountId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "amount": 100}""".formatted(giro, giro)),
                422,
                "STANDING_ORDER_INVALID");
        assertProblem(
                post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "endDate": "2026-05-01", "amount": 100}""".formatted(giro, wohnen)),
                422,
                "STANDING_ORDER_INVALID");
        // the ledger's rules, checked when the order is saved
        assertProblem(
                post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "amount": 100}""".formatted(giro, gehalt)),
                422,
                "CATEGORY_KIND_MISMATCH");
        assertProblem(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Miete", "kind": "expense", "accountId": 999, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "amount": 100}""".formatted(wohnen)), 404, "ACCOUNT_NOT_FOUND");
        // contract validation
        assertProblem(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "weekly",
                 "anchorDate": "2026-06-01", "amount": 0}""".formatted(giro, wohnen)), 400, "VALIDATION");
        assertProblem(post("/api/standing-orders", """
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-06-01", "amount": 100}""".formatted(giro, wohnen)), 400, "VALIDATION"); // no key
        assertProblem(get("/api/standing-orders/999"), 404, "STANDING_ORDER_NOT_FOUND");
    }

    @Test
    void listPerAccountIncludesEndedOrdersAndTransferTargets() throws Exception {
        long rent = rent();
        long annual = transferToAnnualCosts();
        post("/api/standing-orders/" + rent + "/end", """
                {"endDate": "2026-05-01"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ended").value(true));

        get("/api/standing-orders?accountId=" + giro)
                .andExpect(jsonPath("$[*].name").value(contains("Jahreskosten", "Miete")))
                .andExpect(jsonPath("$[1].ended").value(true))
                .andExpect(jsonPath("$[1].endDate").value("2026-05-01"))
                .andExpect(jsonPath("$[0].toAccount.name").value("Jahreskosten"));
        get("/api/standing-orders?accountId=" + jahreskosten)
                .andExpect(jsonPath("$[*].id").value(contains((int) annual)));
        assertProblem(get("/api/standing-orders?accountId=999"), 404, "ACCOUNT_NOT_FOUND");
    }

    @Test
    void editEndAndDelete() throws Exception {
        long rent = rent();

        put("/api/standing-orders/" + rent, """
                {"endDate": "2026-12-31", "note": "  neu  "}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endDate").value("2026-12-31"))
                .andExpect(jsonPath("$.note").value("neu"));
        put("/api/standing-orders/" + rent, "{}")
                .andExpect(jsonPath("$.endDate").doesNotExist())
                .andExpect(jsonPath("$.note").doesNotExist());
        post("/api/standing-orders/" + rent + "/end", "{}")
                .andExpect(jsonPath("$.endDate").value("2026-05-10"));
        mvc.perform(MockMvcRequestBuilders.post("/api/standing-orders/" + rent + "/end"))
                .andExpect(jsonPath("$.endDate").value("2026-05-10")); // no body at all
        assertProblem(post("/api/standing-orders/" + rent + "/end", """
                {"endDate": "2025-12-31"}"""), 422, "STANDING_ORDER_INVALID");

        delete("/api/standing-orders/" + rent).andExpect(status().isNoContent());
        assertProblem(delete("/api/standing-orders/" + rent), 404, "STANDING_ORDER_NOT_FOUND");
    }

    @Test
    void nameAndAmountCanBeEditedDirectly() throws Exception {
        long rent = rent(); // today 2026-05-10, due on the 1st

        put("/api/standing-orders/" + rent, """
                {"name": "  Miete Lindenstraße ", "amount": 85000}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Miete Lindenstraße"))
                .andExpect(jsonPath("$.amounts[*].validFrom").value(contains("2026-01-01", "2026-06-01")))
                .andExpect(jsonPath("$.upcoming[*].amount").value(contains(85000, 85000, 85000)));

        // Same amount again and no name: nothing changes, no extra version
        put("/api/standing-orders/" + rent, """
                {"amount": 85000}""")
                .andExpect(jsonPath("$.name").value("Miete Lindenstraße"))
                .andExpect(jsonPath("$.amounts", hasSize(2)));

        assertProblem(put("/api/standing-orders/" + rent, """
                {"name": "   "}"""), 422, "STANDING_ORDER_INVALID");
        // Ends before the next due date: a new amount would never apply
        assertProblem(put("/api/standing-orders/" + rent, """
                {"endDate": "2026-05-31", "amount": 1000}"""), 422, "STANDING_ORDER_INVALID");
    }

    @Test
    void orderWithBookingsCantBeDeleted() throws Exception {
        long rent = rent(); // due on the 1st; book June
        clock.setToday(parse("2026-06-01"));
        generator.run();

        assertProblem(delete("/api/standing-orders/" + rent), 409, "STANDING_ORDER_IN_USE");
    }

    @Test
    void amountVersionsAreIdempotentAndShownInTheDetail() throws Exception {
        long rent = rent();
        UUID key = UUID.randomUUID();
        String body = """
                {"validFrom": "2026-07-01", "amount": 90000}""";

        post("/api/standing-orders/" + rent + "/amounts", key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amounts[*].validFrom").value(contains("2026-01-01", "2026-07-01")))
                .andExpect(jsonPath("$.currentAmount").value(80000))
                .andExpect(jsonPath("$.upcoming[*].amount").value(contains(80000, 90000, 90000)));
        get("/api/standing-orders")
                .andExpect(jsonPath("$[0].currentAmount").value(80000))
                .andExpect(jsonPath("$[0].nextAmountChange.validFrom").value("2026-07-01"))
                .andExpect(jsonPath("$[0].nextAmountChange.amount").value(90000));
        post("/api/standing-orders/" + rent + "/amounts", key, body).andExpect(status().isCreated());
        assertProblem(
                post("/api/standing-orders/" + rent + "/amounts", key, body.replace("90000", "1")),
                409,
                "CAPTURE_KEY_REUSED");
        assertProblem(
                post("/api/standing-orders/" + rent + "/amounts", UUID.randomUUID(), """
                {"validFrom": "2025-12-01", "amount": 1}"""),
                422,
                "STANDING_ORDER_INVALID");
    }

    @Test
    void skipAndUndoAnOccurrence() throws Exception {
        long rent = rent();
        clock.setToday(parse("2026-06-02"));
        generator.run();
        long bookingId = ((Number) JsonPath.read(body(get("/api/bookings")), "$.items[0].id")).longValue();

        get("/api/standing-orders/origins?bookingIds=" + bookingId + "&bookingIds=12345")
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].standingOrderId").value(rent))
                .andExpect(jsonPath("$[0].standingOrderName").value("Miete"))
                .andExpect(jsonPath("$[0].dueDate").value("2026-06-01"));

        put("/api/standing-orders/" + rent + "/occurrences/2026-06-01/skip", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("skipped"))
                .andExpect(jsonPath("$.bookingId").doesNotExist());
        assertProblem(get("/api/bookings/" + bookingId), 404, "BOOKING_NOT_FOUND");

        delete("/api/standing-orders/" + rent + "/occurrences/2026-06-01/skip")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("booked"))
                .andExpect(jsonPath("$.bookingId").isNumber());
        get("/api/accounts/" + giro).andExpect(jsonPath("$.balance").value(-80000));

        assertProblem(
                put("/api/standing-orders/" + rent + "/occurrences/2026-06-02/skip", ""), 422, "OCCURRENCE_INVALID");
        assertProblem(
                put("/api/standing-orders/" + rent + "/occurrences/2026-05-01/skip", ""), 422, "OCCURRENCE_INVALID");
    }

    @Test
    void monthlyOverview() throws Exception {
        long salary = id(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Gehalt", "kind": "income", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-05-28", "amount": 300000}""".formatted(giro, gehalt)));
        long rent = rent();
        long annual = transferToAnnualCosts();
        post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Haftpflicht", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "yearly",
                 "anchorDate": "2026-06-15", "amount": 12000}""".formatted(jahreskosten, versicherung))
                .andExpect(status().isCreated());
        post("/api/standing-orders/" + rent + "/amounts", UUID.randomUUID(), """
                {"validFrom": "2026-07-01", "amount": 90000}""")
                .andExpect(status().isCreated());
        put("/api/standing-orders/" + rent + "/occurrences/2026-06-01/skip", "").andExpect(status().isOk());

        // no account marked for the yearly costs: no recommendation at all (WP-55)
        get("/api/standing-orders/overview?accountId=%d&year=2026&month=6".formatted(giro))
                .andExpect(jsonPath("$.recommendations", hasSize(0)))
                .andExpect(jsonPath("$.transfers.items[0].recommendedAmount").doesNotExist());
        patch("/api/accounts/" + jahreskosten, """
                {"annualCostsReserve": true}""").andExpect(status().isOk());

        get("/api/standing-orders/overview?accountId=%d&year=2026&month=6".formatted(giro))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.year").value(2026))
                .andExpect(jsonPath("$.month").value(6))
                .andExpect(jsonPath("$.income.items[0].standingOrderId").value(salary))
                .andExpect(jsonPath("$.income.items[0].dueDate").value("2026-06-28"))
                .andExpect(jsonPath("$.income.items[0].category.main").value("Gehalt"))
                .andExpect(jsonPath("$.income.total").value(300000))
                .andExpect(jsonPath("$.costs.items[0].name").value("Miete"))
                .andExpect(jsonPath("$.costs.items[0].status").value("skipped"))
                .andExpect(jsonPath("$.costs.items[0].nextAmountChange.amount").value(90000))
                .andExpect(jsonPath("$.costs.total").value(0)) // skipped: counts in no sum
                .andExpect(jsonPath("$.transfers.items[0].standingOrderId").value(annual))
                .andExpect(jsonPath("$.transfers.items[0].toAccount.name").value("Jahreskosten"))
                .andExpect(jsonPath("$.transfers.items[0].recommendedAmount").value(1000))
                .andExpect(jsonPath("$.transfers.total").value(2500)) // the actual amount, not the recommendation
                .andExpect(jsonPath("$.left").value(300000 - 2500))
                .andExpect(jsonPath("$.recommendations[0].account.name").value("Jahreskosten"))
                .andExpect(jsonPath("$.recommendations[0].recommendedMonthly").value(1000))
                .andExpect(jsonPath("$.recommendations[0].actualMonthly").value(2500))
                .andExpect(jsonPath("$.recommendations[0].yearlyTotal").value(12000))
                .andExpect(jsonPath("$.recommendations[0].paidFrom[0].name").value("Haftpflicht"))
                .andExpect(jsonPath("$.recommendations[0].paidFrom[0].account.name")
                        .value("Jahreskosten"))
                .andExpect(
                        jsonPath("$.recommendations[0].paidFrom[0].nextDueDate").value("2026-06-15"))
                .andExpect(jsonPath("$.plannedChanges[0].validFrom").value("2026-07-01"))
                .andExpect(jsonPath("$.plannedChanges[0].previousAmount").value(80000))
                .andExpect(jsonPath("$.errors", hasSize(0)));

        // the yearly cost is booked from the sub-account, so it shows in that account's overview, in its month only
        get("/api/standing-orders/overview?accountId=%d&year=2026&month=6".formatted(jahreskosten))
                .andExpect(jsonPath("$.costs.items[*].name").value(contains("Haftpflicht")))
                .andExpect(jsonPath("$.costs.items[0].category.subcategory").value("Haftpflicht"));
        get("/api/standing-orders/overview?accountId=%d&year=2026&month=7".formatted(jahreskosten))
                .andExpect(jsonPath("$.costs.items", hasSize(0)));

        // default month: the current one (10.05.2026)
        get("/api/standing-orders/overview?accountId=" + giro)
                .andExpect(jsonPath("$.month").value(5))
                .andExpect(jsonPath("$.income.items[0].dueDate").value("2026-05-28"));
        assertProblem(get("/api/standing-orders/overview?accountId=999"), 404, "ACCOUNT_NOT_FOUND");
        assertProblem(get("/api/standing-orders/overview?accountId=%d&month=13".formatted(giro)), 400, "VALIDATION");
    }

    @Test
    void bookingErrorIsShownOnTheOrderAndInTheOverview() throws Exception {
        long rent = rent();
        patch("/api/categories/" + wohnen, """
                {"archived": true}""").andExpect(status().isOk());
        clock.setToday(parse("2026-06-01"));
        generator.run();

        get("/api/standing-orders/" + rent)
                .andExpect(jsonPath("$.bookingError").value("Die Kategorie „Wohnen“ ist archiviert."));
        get("/api/standing-orders/overview?accountId=" + giro)
                .andExpect(jsonPath("$.errors[0].standingOrderId").value(rent))
                .andExpect(jsonPath("$.errors[0].message").value("Die Kategorie „Wohnen“ ist archiviert."))
                .andExpect(jsonPath("$.costs.items[0].bookingError").isString())
                .andExpect(jsonPath("$.costs.items[0].status").value("planned"));
    }

    private long rent() throws Exception {
        return id(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Miete", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2026-01-01", "amount": 80000}""".formatted(giro, wohnen))
                .andExpect(status().isCreated()));
    }

    private long transferToAnnualCosts() throws Exception {
        return id(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Jahreskosten", "kind": "transfer", "accountId": %d, "toAccountId": %d, "interval": "monthly",
                 "anchorDate": "2026-05-02", "amount": 2500}""".formatted(giro, jahreskosten))
                .andExpect(status().isCreated()));
    }
}
