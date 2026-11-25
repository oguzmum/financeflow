package financeflow.planning.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.planning.WishlistService;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** {@code /wishlist} (WP-48, FR-WL-1 to FR-WL-3): CRUD, transitions, settings, status CHECKs, category references. */
class WishlistApiIT extends ApiTestSupport {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Berlin"));

    @Autowired
    private WishlistService wishlist;

    private long wish(String name, long price, String extra) throws Exception {
        return id(post("/api/wishlist/items", """
                {"name": "%s", "price": %d%s}""".formatted(name, price, extra)).andExpect(status().isCreated()));
    }

    @Test
    void createsWithDefaultsAndComputesAgeHighlightAndCountedPrice() throws Exception {
        post("/api/wishlist/items", """
                {"name": "  Fahrrad ", "price": 120000, "expectedPrice": 90000, "reason": "Pendeln",
                 "addedOn": "%s", "url": "https://example.org/rad", "note": " "}""".formatted(TODAY.minusDays(90)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Fahrrad"))
                .andExpect(jsonPath("$.priority").value("medium"))
                .andExpect(jsonPath("$.status").value("open"))
                .andExpect(jsonPath("$.countedPrice").value(90_000))
                .andExpect(jsonPath("$.excludeFromExpenses").value(false))
                .andExpect(jsonPath("$.ageDays").value(90))
                .andExpect(jsonPath("$.highlight").value("notice"))
                .andExpect(jsonPath("$.note").doesNotExist())
                .andExpect(jsonPath("$.closedOn").doesNotExist());

        post("/api/wishlist/items", """
                {"name": "Kopfhörer", "price": 15000}""")
                .andExpect(jsonPath("$.addedOn").value(TODAY.toString()))
                .andExpect(jsonPath("$.ageText").value("0 Tage"))
                .andExpect(jsonPath("$.highlight").value("none"));
    }

    @Test
    void listsByStatusWithTheSummaryOfAllWishes() throws Exception {
        long rad = wish("Rad", 100_000, ", \"priority\": \"high\", \"expectedPrice\": 80000");
        wish("Buch", 2_000, ", \"excludeFromExpenses\": true, \"priority\": \"low\"");
        long lampe = wish("Lampe", 5_000, ", \"addedOn\": \"%s\"".formatted(TODAY.minusDays(10)));
        long tasse = wish("Tasse", 1_500, "");
        post("/api/wishlist/items/" + lampe + "/buy", "{}").andExpect(status().isOk());
        post("/api/wishlist/items/" + tasse + "/drop", """
                {"dropReason": "brauche ich nicht"}""").andExpect(status().isOk());

        get("/api/wishlist/items")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].name").value(contains("Rad", "Buch")))
                .andExpect(jsonPath("$.summary.openCount").value(2))
                .andExpect(jsonPath("$.summary.boughtCount").value(1))
                .andExpect(jsonPath("$.summary.droppedCount").value(1))
                .andExpect(jsonPath("$.summary.openListTotal").value(102_000))
                .andExpect(jsonPath("$.summary.openCountedTotal").value(82_000))
                .andExpect(jsonPath("$.summary.plannedExpense").value(80_000))
                .andExpect(jsonPath("$.summary.plannedCategoryId").doesNotExist())
                .andExpect(jsonPath("$.summary.perPriority.high").value(100_000))
                .andExpect(jsonPath("$.summary.perPriority.medium").value(0))
                .andExpect(jsonPath("$.summary.perPriority.low").value(2_000))
                .andExpect(jsonPath("$.summary.boughtYears[0].year").value(TODAY.getYear()))
                .andExpect(jsonPath("$.summary.boughtYears[0].paidTotal").value(5_000))
                .andExpect(jsonPath("$.summary.boughtYears[0].averageDays").value(10))
                .andExpect(jsonPath("$.summary.droppedListTotal").value(1_500));

        get("/api/wishlist/items?status=bought")
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].paidPrice").value(5_000))
                .andExpect(jsonPath("$.items[0].closedOn").value(TODAY.toString()))
                .andExpect(jsonPath("$.items[0].ageDays").value(10));
        get("/api/wishlist/items?status=dropped")
                .andExpect(jsonPath("$.items[0].dropReason").value("brauche ich nicht"));
        get("/api/wishlist/items/" + rad).andExpect(jsonPath("$.priority").value("high"));
        assertProblem(get("/api/wishlist/items?status=weg"), 400, "VALIDATION");
    }

    @Test
    void buyDropReopenAndDelete() throws Exception {
        long id =
                wish("Kamera", 50_000, ", \"expectedPrice\": 42000, \"addedOn\": \"%s\"".formatted(TODAY.minusDays(5)));

        post("/api/wishlist/items/" + id + "/buy", "{}")
                .andExpect(jsonPath("$.status").value("bought"))
                .andExpect(jsonPath("$.paidPrice").value(42_000))
                .andExpect(jsonPath("$.highlight").value("none"));
        assertProblem(post("/api/wishlist/items/" + id + "/drop", "{}"), 422, "WISH_STATUS");

        // editing a bought wish can change the purchase
        put("/api/wishlist/items/" + id, """
                {"name": "Kamera", "price": 50000, "addedOn": "%s", "paidPrice": 39900, "boughtOn": "%s"}""".formatted(TODAY.minusDays(5), TODAY.minusDays(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("bought"))
                .andExpect(jsonPath("$.paidPrice").value(39_900))
                .andExpect(jsonPath("$.expectedPrice").doesNotExist())
                .andExpect(jsonPath("$.ageDays").value(4));

        post("/api/wishlist/items/" + id + "/reopen", "{}")
                .andExpect(jsonPath("$.status").value("open"))
                .andExpect(jsonPath("$.paidPrice").doesNotExist())
                .andExpect(jsonPath("$.closedOn").doesNotExist());
        assertProblem(post("/api/wishlist/items/" + id + "/reopen", "{}"), 422, "WISH_STATUS");

        post("/api/wishlist/items/" + id + "/drop", """
                {"closedOn": "%s", "dropReason": "zu teuer"}""".formatted(TODAY.minusDays(2)))
                .andExpect(jsonPath("$.status").value("dropped"))
                .andExpect(jsonPath("$.closedOn").value(TODAY.minusDays(2).toString()));

        delete("/api/wishlist/items/" + id).andExpect(status().isNoContent());
        assertProblem(get("/api/wishlist/items/" + id), 404, "WISH_NOT_FOUND");
        assertProblem(delete("/api/wishlist/items/" + id), 404, "WISH_NOT_FOUND");
    }

    @Test
    void rejectsInvalidInputWithFieldErrorsOrRules() throws Exception {
        assertProblem(post("/api/wishlist/items", """
                {"name": "", "price": 0, "url": "ftp://x"}"""), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[*].field")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("name", "price", "url")));
        assertProblem(post("/api/wishlist/items", """
                {"name": "x", "price": 1, "addedOn": "%s"}""".formatted(TODAY.plusDays(1))), 422, "WISH_INVALID");
        long id = wish("x", 1, ", \"addedOn\": \"%s\"".formatted(TODAY.minusDays(3)));
        assertProblem(
                post("/api/wishlist/items/" + id + "/buy", """
                {"closedOn": "%s"}""".formatted(TODAY.minusDays(4))), 422, "WISH_INVALID");
        assertProblem(
                post("/api/wishlist/items/" + id + "/buy", """
                {"closedOn": "%s"}""".formatted(TODAY.plusDays(1))), 422, "WISH_INVALID");
    }

    @Test
    void statusChecksHoldInTheDatabase() throws Exception {
        long id = wish("x", 100, ", \"addedOn\": \"%s\"".formatted(TODAY.minusDays(3)));
        assertViolates(
                "wish_item_bought_fields",
                "UPDATE wish_item SET status = 'bought', closed_on = ? WHERE id = ?",
                TODAY,
                id);
        assertViolates("wish_item_open_fields", "UPDATE wish_item SET paid_price = 1 WHERE id = ?", id);
        assertViolates(
                "wish_item_dropped_fields",
                "UPDATE wish_item SET status = 'dropped', closed_on = ?, paid_price = 1 WHERE id = ?",
                TODAY,
                id);
        assertViolates(
                "wish_item_closed_after_added",
                "UPDATE wish_item SET status = 'dropped', closed_on = ? WHERE id = ?",
                TODAY.minusDays(4),
                id);
        assertViolates("wishlist_settings_long_after_notice", "UPDATE wishlist_settings SET long_days = notice_days");
        assertViolates("wishlist_settings_single_row", "INSERT INTO wishlist_settings (id) VALUES (2)");
    }

    @Test
    void settingsValidateThresholdsAndTheExpenseCategory() throws Exception {
        get("/api/wishlist/settings")
                .andExpect(jsonPath("$.noticeDays").value(90))
                .andExpect(jsonPath("$.longDays").value(365))
                .andExpect(jsonPath("$.plannedCategoryId").doesNotExist());

        long sonstiges = expenseCategory("Sonstiges", "variable");
        long sub = subcategory("Kleinkram", "expense", sonstiges);
        long gehalt = incomeCategory("Gehalt");

        put("/api/wishlist/settings", """
                {"noticeDays": 30, "longDays": 60, "plannedCategoryId": %d}""".formatted(sub))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.plannedCategoryId").value(sub));
        assertProblem(put("/api/wishlist/settings", """
                {"noticeDays": 60, "longDays": 60}"""), 422, "WISHLIST_SETTINGS_INVALID");
        assertProblem(put("/api/wishlist/settings", """
                {"noticeDays": 30, "longDays": 60, "plannedCategoryId": %d}""".formatted(gehalt)), 422, "WISHLIST_SETTINGS_INVALID");
        assertProblem(put("/api/wishlist/settings", """
                {"noticeDays": 30, "longDays": 60, "plannedCategoryId": 999}"""), 422, "WISHLIST_SETTINGS_INVALID");
        assertProblem(put("/api/wishlist/settings", """
                {"noticeDays": 0, "longDays": 4000}"""), 400, "VALIDATION");

        // the new thresholds apply on the next read
        wish("alt", 100, ", \"addedOn\": \"%s\"".formatted(TODAY.minusDays(60)));
        get("/api/wishlist/items").andExpect(jsonPath("$.items[0].highlight").value("long"));
    }

    @Test
    void deletingThePlannedCategoryClearsItAndAMergeRepointsIt() throws Exception {
        long alt = expenseCategory("Alt", "variable");
        long neu = expenseCategory("Neu", "variable");
        put("/api/wishlist/settings", """
                {"noticeDays": 90, "longDays": 365, "plannedCategoryId": %d}""".formatted(alt)).andExpect(status().isOk());

        wishlist.repointPlannedCategory(alt, neu);
        get("/api/wishlist/settings").andExpect(jsonPath("$.plannedCategoryId").value(neu));
        wishlist.repointPlannedCategory(alt, 12345); // not the planned one: nothing changes
        get("/api/wishlist/settings").andExpect(jsonPath("$.plannedCategoryId").value(neu));

        // an archived category keeps working
        patch("/api/categories/" + neu, """
                {"archived": true}""").andExpect(status().isOk());
        get("/api/wishlist/settings").andExpect(jsonPath("$.plannedCategoryId").value(neu));

        delete("/api/categories/" + neu).andExpect(status().isNoContent());
        get("/api/wishlist/settings").andExpect(jsonPath("$.plannedCategoryId").doesNotExist());
    }

    private void assertViolates(String constraint, String sql, Object... args) {
        assertThatThrownBy(() -> dsl.execute(sql, args)).hasMessageContaining(constraint);
    }
}
