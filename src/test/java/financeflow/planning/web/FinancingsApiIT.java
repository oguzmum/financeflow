package financeflow.planning.web;

import static financeflow.ledger.schema.Tables.BOOKING;
import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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

/**
 * {@code /financings} (WP-42, ADR-0010) against the contract: create with computed figures, idempotency, rules, the
 * generator (catch-up, no double bookings), skip/undo, terms, extra payments, balance checks, delete, and the three
 * read models fed by the schedule (booking origins, monthly overview, projection).
 */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class FinancingsApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private BookingGenerator generator;

    private long giro;
    private long kredit;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-25"));
        giro = account("Girokonto", "checking", "private");
        kredit = subcategory("Kredit", "expense", expenseCategory("Mobilität", "fixed"));
        gehalt = incomeCategory("Gehalt");
    }

    @Test
    void createReturnsTheFinancingWithItsComputedFigures() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", "2029-11-01"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Auto"))
                .andExpect(jsonPath("$.account.name").value("Girokonto"))
                .andExpect(jsonPath("$.category.main").value("Mobilität"))
                .andExpect(jsonPath("$.category.subcategory").value("Kredit"))
                .andExpect(jsonPath("$.principal").value(2_400_000))
                .andExpect(jsonPath("$.interestRate").value(4.99))
                .andExpect(jsonPath("$.installment").value(29_900))
                .andExpect(jsonPath("$.remainingToday").value(2_400_000))
                .andExpect(jsonPath("$.paidOff").value(false))
                .andExpect(jsonPath("$.payoffDate").value("2029-11-01"))
                .andExpect(jsonPath("$.installmentsLeft").value(36))
                .andExpect(jsonPath("$.balloon.dueDate").value("2029-11-01"))
                .andExpect(jsonPath("$.balloon.balloon").value(true))
                .andExpect(jsonPath("$.bookFrom").value("2026-11-25"))
                .andExpect(jsonPath("$.nextPayment.dueDate").value("2026-12-01"))
                .andExpect(jsonPath("$.nextPayment.interest").value(9_980)) // 24.000 × 4,99 % / 12
                .andExpect(jsonPath("$.terms[0].validFrom").value("2026-12-01"))
                .andExpect(jsonPath("$.assumed").value(false)));

        get("/api/financings/" + id + "/schedule")
                .andExpect(jsonPath("$", hasSize(36)))
                .andExpect(jsonPath("$[0].status").value("planned"))
                .andExpect(jsonPath("$[0].kind").value("installment"))
                .andExpect(jsonPath("$[35].last").value(true))
                .andExpect(jsonPath("$[35].remaining").value(0));
        get("/api/financings")
                .andExpect(jsonPath("$[*].name").value(contains("Auto")))
                .andExpect(jsonPath("$[0].firstDueDate").value("2026-12-01"));
        assertThat(dsl.fetchCount(BOOKING)).isZero();
    }

    @Test
    void createIsIdempotentPerKeyAndChecksTheRules() throws Exception {
        UUID key = UUID.randomUUID();
        long first = id(post("/api/financings", key, car("2026-12-01", null)).andExpect(status().isCreated()));
        post("/api/financings", key, car("2026-12-01", null))
                .andExpect(jsonPath("$.id").value(first));
        assertProblem(post("/api/financings", key, car("2027-01-01", null)), 409, "CAPTURE_KEY_REUSED");

        // the installment doesn't cover 1 % of 1.000.000 € per year
        assertProblem(
                post("/api/financings", UUID.randomUUID(), """
                {"name": "Zu klein", "accountId": %d, "categoryId": %d, "principal": 100000000,
                 "interestRate": 12, "installment": 100, "firstDueDate": "2027-01-01"}""".formatted(giro, kredit)), 422, "INSTALLMENT_TOO_LOW");
        assertProblem(
                post("/api/financings", UUID.randomUUID(), """
                {"name": "Falsch", "accountId": %d, "categoryId": %d, "principal": 1000,
                 "interestRate": 0, "installment": 100, "firstDueDate": "2027-01-01"}""".formatted(giro, gehalt)), 422, "CATEGORY_KIND_MISMATCH");
        assertProblem(
                post("/api/financings", UUID.randomUUID(), """
                {"name": "Schlussrate", "accountId": %d, "categoryId": %d, "principal": 1000,
                 "interestRate": 0, "installment": 100, "firstDueDate": "2027-01-31",
                 "lastDueDate": "2027-03-15"}""".formatted(giro, kredit)), 422, "FINANCING_INVALID");
        assertProblem(post("/api/financings", car("2026-12-01", null)), 400, "VALIDATION"); // no key
        assertProblem(get("/api/financings/999"), 404, "FINANCING_NOT_FOUND");
    }

    @Test
    void previewComputesWithoutSaving() throws Exception {
        post("/api/financings/preview", car("2026-12-01", "2029-11-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payments").value(36))
                .andExpect(jsonPath("$.installment").value(29_900))
                .andExpect(jsonPath("$.lastPayment.balloon").value(true))
                .andExpect(jsonPath("$.payoffDate").value("2029-11-01"))
                .andExpect(jsonPath("$.assumed").value(false));
        get("/api/financings").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void existingLoanStartsFromTheBankBalanceAndBooksFromToday() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), """
                {"name": "Handy", "accountId": %d, "categoryId": %d, "principal": 118800, "interestRate": 0,
                 "installment": 4950, "firstDueDate": "2025-06-25", "remainingToday": 29700}""".formatted(giro, kredit))
                .andExpect(status().isCreated())
                // the payment due today is booked right away, from the bank's balance
                .andExpect(jsonPath("$.remainingToday").value(24_750))
                .andExpect(jsonPath("$.balanceChecks[0].date").value("2026-11-25"))
                .andExpect(jsonPath("$.balanceChecks[0].remaining").value(29_700))
                .andExpect(jsonPath("$.payoffDate").value("2027-04-25")));

        get("/api/financings/" + id + "/schedule")
                .andExpect(jsonPath("$[0].status").value("not_booked"))
                .andExpect(jsonPath("$[17].dueDate").value("2026-11-25"))
                .andExpect(jsonPath("$[17].status").value("booked"));
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(1);
    }

    @Test
    void generatorCatchesUpOncePerPaymentAndSkipUndoWork() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", null))
                .andExpect(status().isCreated()));

        clock.setToday(parse("2027-02-10")); // the server was down since November
        generator.run();
        generator.run();
        assertThat(bookingDates()).containsExactly(parse("2026-12-01"), parse("2027-01-01"), parse("2027-02-01"));

        // the booking list badge: origins name the financing
        long bookingId = dsl.select(BOOKING.ID)
                .from(BOOKING)
                .where(BOOKING.BOOKING_DATE.eq(parse("2027-01-01")))
                .fetchOne(BOOKING.ID);
        get("/api/standing-orders/origins?bookingIds=" + bookingId)
                .andExpect(jsonPath("$[0].financingId").value((int) id))
                .andExpect(jsonPath("$[0].financingName").value("Auto"))
                .andExpect(jsonPath("$[0].paymentKind").value("installment"))
                .andExpect(jsonPath("$[0].standingOrderId").doesNotExist());

        // skipping a booked payment deletes its booking; the interest goes onto the debt
        put("/api/financings/" + id + "/payments/2027-01-01/installment/skip", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("skipped"))
                .andExpect(jsonPath("$.principal").isNumber());
        assertThat(bookingDates()).containsExactly(parse("2026-12-01"), parse("2027-02-01"));
        generator.run();
        assertThat(bookingDates()).hasSize(2);

        delete("/api/financings/" + id + "/payments/2027-01-01/installment/skip")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("booked"));
        assertThat(bookingDates()).hasSize(3);

        assertProblem(
                put("/api/financings/" + id + "/payments/2027-01-15/installment/skip", ""), 422, "PAYMENT_INVALID");
        assertProblem(delete("/api/financings/" + id), 409, "FINANCING_IN_USE");
    }

    @Test
    void termsExtraPaymentsChecksAndDelete() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", null))
                .andExpect(status().isCreated()));
        int before = JsonPath.read(body(get("/api/financings/" + id)), "$.installmentsLeft");

        post("/api/financings/" + id + "/extra-payments", """
                {"dueDate": "2027-06-15", "amount": 500000}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraPayments[0].status").value("planned"))
                .andExpect(jsonPath("$.hasExtraPayments").value(true));
        int after = JsonPath.read(body(get("/api/financings/" + id)), "$.installmentsLeft");
        assertThat(after).isLessThan(before);
        assertProblem(post("/api/financings/" + id + "/extra-payments", """
                {"dueDate": "2026-11-01", "amount": 100}"""), 422, "FINANCING_INVALID");

        post("/api/financings/" + id + "/terms", """
                {"validFrom": "2028-01-01", "interestRate": 6.5, "installment": 35000, "assumed": true}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms", hasSize(2)))
                .andExpect(jsonPath("$.assumed").value(true))
                .andExpect(jsonPath("$.assumedRate").value(6.5))
                .andExpect(jsonPath("$.fixedRateEnd").value("2027-12-01"));
        assertProblem(post("/api/financings/" + id + "/terms", """
                {"validFrom": "2026-11-01", "interestRate": 1, "installment": 35000, "assumed": false}"""), 422, "FINANCING_INVALID");
        delete("/api/financings/" + id + "/terms/2028-01-01").andExpect(jsonPath("$.terms", hasSize(1)));

        post("/api/financings/" + id + "/balance-checks", """
                {"date": "2026-11-20", "remaining": 2300000}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanceChecks[0].computed").value(2_400_000))
                .andExpect(jsonPath("$.remainingToday").value(2_300_000));
        assertProblem(post("/api/financings/" + id + "/balance-checks", """
                {"date": "2026-12-20", "remaining": 1}"""), 422, "FINANCING_INVALID");

        patch("/api/financings/" + id, """
                {"name": "Kombi", "note": "Autohaus"}""")
                .andExpect(jsonPath("$.name").value("Kombi"))
                .andExpect(jsonPath("$.note").value("Autohaus"));
        delete("/api/financings/" + id).andExpect(status().isNoContent());
        get("/api/financings").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void projectionCountsPaymentsWhenDueAndFlagsAssumedMonths() throws Exception {
        post("/api/financings", UUID.randomUUID(), """
                {"name": "Baufinanzierung", "accountId": %d, "categoryId": %d, "principal": 28000000,
                 "interestRate": 3.6, "installment": 126000, "firstDueDate": "2026-12-30",
                 "fixedRateEnd": "2027-03-30", "followUpRate": 4}""".formatted(giro, kredit))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.terms[1].validFrom").value("2027-04-30"))
                .andExpect(jsonPath("$.terms[1].assumed").value(true));

        // months: Nov 2026 (rest), Dec, Jan, Feb, Mar, Apr ...
        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(jsonPath("$.months[0].outflows").value(0))
                .andExpect(jsonPath("$.months[1].outflows").value(-126_000))
                .andExpect(jsonPath("$.months[1].endBalance").value(-126_000))
                .andExpect(jsonPath("$.months[4].assumed").doesNotExist())
                .andExpect(jsonPath("$.months[5].assumed").value(true))
                // the remaining debt isn't subtracted: only the five payments
                .andExpect(jsonPath("$.endBalance").value(-5 * 126_000));
        get("/api/projection?group=total&months=6&variable=false")
                .andExpect(jsonPath("$.endBalance").value(-5 * 126_000))
                .andExpect(jsonPath("$.months[5].assumed").value(true));
    }

    @Test
    void monthlyOverviewListsThePaymentUnderCosts() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", null))
                .andExpect(status().isCreated()));

        get("/api/standing-orders/overview?accountId=%d&year=2026&month=12".formatted(giro))
                .andExpect(jsonPath("$.costs.items", hasSize(1)))
                .andExpect(jsonPath("$.costs.items[0].financingId").value((int) id))
                .andExpect(jsonPath("$.costs.items[0].standingOrderId").doesNotExist())
                .andExpect(jsonPath("$.costs.items[0].name").value("Auto"))
                .andExpect(jsonPath("$.costs.items[0].amount").value(29_900))
                .andExpect(jsonPath("$.costs.items[0].status").value("planned"))
                .andExpect(jsonPath("$.costs.total").value(29_900))
                .andExpect(jsonPath("$.left").value(-29_900));
    }

    @Test
    void oneOffPaymentCountsInItsMonthAndIsBookedOnce() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), """
                {"name": "BAföG", "accountId": %d, "categoryId": %d, "principal": 790000, "interestRate": 0,
                 "installment": 0, "firstDueDate": "2027-02-15", "lastDueDate": "2027-02-15"}""".formatted(giro, kredit))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.installment").value(0))
                .andExpect(jsonPath("$.remainingToday").value(790_000))
                .andExpect(jsonPath("$.nextPayment.payment").value(790_000)));

        get("/api/projection?account=%d&months=6&variable=false".formatted(giro))
                .andExpect(jsonPath("$.months[2].outflows").value(0))
                .andExpect(jsonPath("$.months[3].outflows").value(-790_000))
                .andExpect(jsonPath("$.endBalance").value(-790_000));
        assertProblem(post("/api/financings/" + id + "/terms", """
                {"validFrom": "2027-03-01", "interestRate": 0, "installment": 100, "assumed": false}"""), 422, "FINANCING_INVALID");

        clock.setToday(parse("2027-04-01"));
        generator.run();
        generator.run();
        assertThat(bookingDates()).containsExactly(parse("2027-02-15"));
        get("/api/financings/" + id).andExpect(jsonPath("$.paidOff").value(true));
    }

    @Test
    void repaymentComparisonComputesWithoutSaving() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", "2029-11-01"))
                .andExpect(status().isCreated()));
        String path = "/api/financings/" + id + "/repayment-comparison";
        String body = """
                {"amount": 303000, "date": "%s", "saleTax": 0, "feePermille": 10, "returnPermille": 0,
                 "savingsPermille": 0, "gainsTaxPermille": 0}""";

        post(path, body.formatted("2027-01-15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.horizon").value("2029-11-01"))
                .andExpect(jsonPath("$.variants[*].kind").value(contains("keep", "savings", "repay")))
                .andExpect(jsonPath("$.variants[0].endValue").value(303_000))
                .andExpect(jsonPath("$.best").value("repay"))
                .andExpect(jsonPath("$.repayment.amount").value(300_000))
                .andExpect(jsonPath("$.repayment.fee").value(3_000))
                .andExpect(jsonPath("$.breakEvenPermille").isNumber());
        get("/api/financings/" + id).andExpect(jsonPath("$.extraPayments", hasSize(0)));

        assertProblem(post(path, body.formatted("2026-11-25")), 422, "FINANCING_INVALID"); // today
        assertProblem(post(path, body.formatted("2027-01-15").replace("303000", "0")), 400, "VALIDATION");
        assertProblem(
                post("/api/financings/999/repayment-comparison", body.formatted("2027-01-15")),
                404,
                "FINANCING_NOT_FOUND");
    }

    @Test
    void termsWithoutARateAreRefused() throws Exception {
        long id = id(post("/api/financings", UUID.randomUUID(), car("2026-12-01", null))
                .andExpect(status().isCreated()));
        assertProblem(post("/api/financings/" + id + "/terms", """
                {"validFrom": "2028-01-01", "interestRate": 0, "installment": 0, "assumed": false}"""), 422, "FINANCING_INVALID");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private String car(String first, String last) {
        return """
                {"name": "Auto", "accountId": %d, "categoryId": %d, "principal": 2400000, "interestRate": 4.99,
                 "installment": 29900, "firstDueDate": "%s"%s}""".formatted(giro, kredit, first, last == null ? "" : ", \"lastDueDate\": \"" + last + "\"");
    }

    private List<LocalDate> bookingDates() {
        return dsl.select(BOOKING.BOOKING_DATE)
                .from(BOOKING)
                .orderBy(BOOKING.BOOKING_DATE)
                .fetch(BOOKING.BOOKING_DATE);
    }
}
