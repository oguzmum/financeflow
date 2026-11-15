package financeflow.ledger.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** {@code /bookings} (WP-26/27): capture, edit, delete, transaction list (FR-TX-1 to FR-TX-4). */
class BookingsApiIT extends ApiTestSupport {

    private long giro;
    private long bar;
    private long essen;
    private long cafe;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        giro = account("Girokonto", "checking", "private");
        bar = account("Bargeld", "cash", "private");
        essen = expenseCategory("Essen & Trinken", "variable");
        cafe = subcategory("Café", "expense", essen);
        gehalt = incomeCategory("Gehalt");
    }

    // --- capture (FR-TX-1, FR-TX-2, QA-12) ---------------------------------------------------------------------------

    @Test
    void expenseIsCreatedWithNamesInTheResponse() throws Exception {
        post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-01-20", "amount": 380, "accountId": %d, "categoryId": %d,
                 "note": "  Cappuccino ", "description": "   "}""".formatted(bar, cafe))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.kind").value("expense"))
                .andExpect(jsonPath("$.date").value("2026-01-20"))
                .andExpect(jsonPath("$.amount").value(380))
                .andExpect(jsonPath("$.account.id").value(bar))
                .andExpect(jsonPath("$.account.name").value("Bargeld"))
                .andExpect(jsonPath("$.category.id").value(cafe))
                .andExpect(jsonPath("$.category.main").value("Essen & Trinken"))
                .andExpect(jsonPath("$.category.subcategory").value("Café"))
                .andExpect(jsonPath("$.note").value("Cappuccino"))
                .andExpect(jsonPath("$.description").doesNotExist()) // blank = absent
                .andExpect(jsonPath("$.toAccount").doesNotExist())
                .andExpect(jsonPath("$.direction").doesNotExist());
    }

    @Test
    void transferHasATargetAndNoCategory() throws Exception {
        long id = transfer("2026-01-05", 5_000, giro, bar);

        get("/api/bookings/" + id)
                .andExpect(jsonPath("$.kind").value("transfer"))
                .andExpect(jsonPath("$.toAccount.name").value("Bargeld"))
                .andExpect(jsonPath("$.category").doesNotExist());
        get("/api/accounts/" + giro).andExpect(jsonPath("$.balance").value(-5_000));
        get("/api/accounts/" + bar).andExpect(jsonPath("$.balance").value(5_000));
    }

    @Test
    void sameIdempotencyKeyCreatesOnce() throws Exception {
        UUID key = UUID.randomUUID();
        String body = """
                {"kind": "income", "date": "2026-01-28", "amount": 250000, "accountId": %d, "categoryId": %d}""".formatted(giro, gehalt);

        long first = id(post("/api/bookings", key, body).andExpect(status().isCreated()));
        post("/api/bookings", key, body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(first));
        get("/api/accounts/" + giro).andExpect(jsonPath("$.balance").value(250_000));

        assertProblem(post("/api/bookings", key, body.replace("250000", "1")), 409, "CAPTURE_KEY_REUSED");
    }

    @Test
    void invalidCombinationsAre422() throws Exception {
        // expense without category, transfer to the same account, correction through this endpoint
        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-01-20", "amount": 380, "accountId": %d}""".formatted(bar)), 422, "BOOKING_INVALID");
        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "transfer", "date": "2026-01-20", "amount": 380, "accountId": %d, "toAccountId": %d}""".formatted(bar, bar)), 422, "BOOKING_INVALID");
        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "correction", "date": "2026-01-20", "amount": 380, "accountId": %d, "direction": "increase"}""".formatted(bar)), 422, "BOOKING_INVALID");
        // FR-CAT-4: an income category can't be used for an expense
        assertProblem(
                post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-01-20", "amount": 380, "accountId": %d, "categoryId": %d}""".formatted(bar, gehalt)), 422, "CATEGORY_KIND_MISMATCH");
    }

    @Test
    void archivedCategoryIs422() throws Exception {
        patch("/api/categories/" + essen, """
                {"archived": true}""").andExpect(status().isOk());

        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-01-20", "amount": 380, "accountId": %d, "categoryId": %d}""".formatted(bar, cafe)), 422, "CATEGORY_ARCHIVED");
    }

    @Test
    void malformedInputIs400() throws Exception {
        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-01-20", "amount": 0, "accountId": %d, "categoryId": %d}""".formatted(bar, cafe)), 400, "VALIDATION");
        assertProblem(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "20.01.2026", "amount": 380, "accountId": %d, "categoryId": %d}""".formatted(bar, cafe)), 400, "VALIDATION");
        assertProblem(post("/api/bookings", """
                {"kind": "expense", "date": "2026-01-20", "amount": 380, "accountId": %d, "categoryId": %d}""".formatted(bar, cafe)), 400, "VALIDATION"); // no Idempotency-Key
    }

    // --- edit & delete (FR-TX-3) -------------------------------------------------------------------------------------

    @Test
    void putReplacesTheBookingAlsoItsKind() throws Exception {
        long id = expense("2026-01-05", 5_000, giro, cafe, "eigentlich Abheben");

        put("/api/bookings/" + id, """
                {"kind": "transfer", "date": "2026-01-05", "amount": 5000, "accountId": %d, "toAccountId": %d}""".formatted(giro, bar))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kind").value("transfer"))
                .andExpect(jsonPath("$.note").doesNotExist())
                .andExpect(jsonPath("$.category").doesNotExist());
        get("/api/accounts/" + bar).andExpect(jsonPath("$.balance").value(5_000));
    }

    @Test
    void aBookingCantBecomeACorrection() throws Exception {
        long id = expense("2026-01-05", 5_000, giro, cafe, "x");

        assertProblem(put("/api/bookings/" + id, """
                {"kind": "correction", "date": "2026-01-05", "amount": 5000, "accountId": %d, "direction": "decrease"}""".formatted(giro)), 422, "BOOKING_INVALID");
    }

    @Test
    void deleteRemovesTheBooking() throws Exception {
        long id = expense("2026-01-05", 5_000, giro, cafe, "x");

        delete("/api/bookings/" + id).andExpect(status().isNoContent());
        assertProblem(get("/api/bookings/" + id), 404, "BOOKING_NOT_FOUND");
        assertProblem(delete("/api/bookings/" + id), 404, "BOOKING_NOT_FOUND");
        assertProblem(put("/api/bookings/" + id, """
                {"kind": "expense", "date": "2026-01-05", "amount": 1, "accountId": %d, "categoryId": %d}""".formatted(giro, cafe)), 404, "BOOKING_NOT_FOUND");
    }

    @Test
    void closedAccountsKeepTheirBalance() throws Exception {
        long id = expense("2026-01-05", 5_000, bar, cafe, "x");
        income("2026-01-06", 5_000, bar, gehalt);
        put("/api/accounts/" + bar + "/closure", """
                {"closedOn": "2026-01-31"}""").andExpect(status().isOk());

        assertProblem(delete("/api/bookings/" + id), 422, "CLOSED_ACCOUNT_BALANCE_CHANGED");
        assertProblem(
                post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2026-02-01", "amount": 1, "accountId": %d, "categoryId": %d}""".formatted(bar, cafe)),
                422,
                "BOOKING_AFTER_ACCOUNT_CLOSED");
    }

    // --- list (FR-TX-4) ----------------------------------------------------------------------------------------------

    @Test
    void listIsNewestFirstAndFilters() throws Exception {
        long coffee = expense("2026-01-20", 380, bar, cafe, "Cappuccino");
        long dinner = expense("2026-01-21", 4_500, giro, essen, "Pizza");
        long salary = income("2026-01-28", 250_000, giro, gehalt);
        long cash = transfer("2026-01-10", 5_000, giro, bar);

        get("/api/bookings")
                .andExpect(
                        jsonPath("$.items[*].id").value(contains((int) salary, (int) dinner, (int) coffee, (int) cash)))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
        // the account matches both sides of a transfer
        get("/api/bookings?accountId=" + bar)
                .andExpect(jsonPath("$.items[*].id").value(contains((int) coffee, (int) cash)));
        // a main category includes its subcategories
        get("/api/bookings?categoryId=" + essen)
                .andExpect(jsonPath("$.items[*].id").value(contains((int) dinner, (int) coffee)));
        get("/api/bookings?categoryId=" + cafe)
                .andExpect(jsonPath("$.items[*].id").value(contains((int) coffee)));
        get("/api/bookings?kind=transfer").andExpect(jsonPath("$.items[*].id").value(contains((int) cash)));
        get("/api/bookings?from=2026-01-20&to=2026-01-21")
                .andExpect(jsonPath("$.items[*].id").value(contains((int) dinner, (int) coffee)));
    }

    @Test
    void textSearchIsCaseInsensitiveOverNoteDescriptionAndCategoryNames() throws Exception {
        long coffee = expense("2026-01-20", 380, bar, cafe, "Cappuccino");
        long dinner = expense("2026-01-21", 4_500, giro, essen, "Pizza 50% off");
        long salary = income("2026-01-28", 250_000, giro, gehalt);

        get("/api/bookings?q=CAPPU").andExpect(jsonPath("$.items[*].id").value(contains((int) coffee)));
        get("/api/bookings?q=café").andExpect(jsonPath("$.items[*].id").value(contains((int) coffee)));
        get("/api/bookings?q=trinken").andExpect(jsonPath("$.items[*].id").value(contains((int) dinner, (int) coffee)));
        get("/api/bookings?q=gehalt").andExpect(jsonPath("$.items[*].id").value(contains((int) salary)));
        // % is literal, not a wildcard
        mvc.perform(MockMvcRequestBuilders.get("/api/bookings").param("q", "50%"))
                .andExpect(jsonPath("$.items[*].id").value(contains((int) dinner)));
        mvc.perform(MockMvcRequestBuilders.get("/api/bookings").param("q", "%"))
                .andExpect(jsonPath("$.items[*].id").value(contains((int) dinner)));
    }

    @Test
    void cursorPagingReturnsEveryBookingOnce() throws Exception {
        List<Long> created = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            created.add(expense("2026-01-0" + day, 100L * day, bar, cafe, "x"));
            created.add(expense("2026-01-0" + day, 100L * day, bar, cafe, "same day"));
        }
        List<Long> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            String body = body(get("/api/bookings?limit=3" + (cursor == null ? "" : "&cursor=" + cursor))
                    .andExpect(status().isOk()));
            List<Number> ids = JsonPath.read(body, "$.items[*].id");
            ids.forEach(n -> seen.add(n.longValue()));
            List<String> next = JsonPath.read(body, "$..nextCursor");
            cursor = next.isEmpty() ? null : next.getFirst();
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(5);
        assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(created);
    }

    @Test
    void invalidListParametersAre400() throws Exception {
        assertProblem(get("/api/bookings?cursor=nonsense"), 400, "VALIDATION");
        assertProblem(get("/api/bookings?kind=gift"), 400, "VALIDATION");
        assertProblem(get("/api/bookings?limit=0"), 400, "VALIDATION");
        assertProblem(get("/api/bookings?from=yesterday"), 400, "VALIDATION");
    }
}
