package financeflow.ledger.web;

import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;
import static financeflow.ledger.schema.Tables.FINANCING;
import static financeflow.ledger.schema.Tables.STANDING_ORDER;
import static financeflow.ledger.schema.Tables.WISHLIST_SETTINGS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Category merge, move and re-assign (WP-45, ADR-0004 rules 6-8) through the API: every allowed and rejected
 * direction, the preview, the guard, and that everything pointing at a category follows it.
 */
class CategoryRestructuringApiIT extends ApiTestSupport {

    private long giro;
    // expenses: Freizeit (variable) with Kino, Sport; Kultur (variable) with kino, Theater; Wohnen (fixed) with Miete
    private long freizeit, kino, sport, kultur, kulturKino, theater, wohnen, miete, hobby;
    private long gehalt, bonus;

    @BeforeEach
    void seed() throws Exception {
        giro = account("Girokonto", "checking", "private");
        freizeit = expenseCategory("Freizeit", "variable");
        kino = subcategory("Kino", "expense", freizeit);
        sport = subcategory("Sport", "expense", freizeit);
        kultur = expenseCategory("Kultur", "variable");
        kulturKino = subcategory("kino", "expense", kultur);
        theater = subcategory("Theater", "expense", kultur);
        wohnen = expenseCategory("Wohnen", "fixed");
        miete = subcategory("Miete", "expense", wohnen);
        hobby = expenseCategory("Hobby", "variable");
        gehalt = incomeCategory("Gehalt");
        bonus = incomeCategory("Bonus");
    }

    // --- merge -------------------------------------------------------------------------------------------------------

    @Test
    void subIntoSubRepointsTheBookingsAndDeletesTheSource() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, kino, "Film");
        long b = expense("2025-04-02", 2_500, giro, kino, "Film 2");

        merge(kino, theater, true)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source.name").value("Freizeit › Kino"))
                .andExpect(jsonPath("$.target.name").value("Kultur › Theater"))
                .andExpect(jsonPath("$.bookings.count").value(2))
                .andExpect(jsonPath("$.bookings.sum").value(3_500))
                .andExpect(jsonPath("$.bookings.first").value("2025-03-01"))
                .andExpect(jsonPath("$.bookings.last").value("2025-04-02"))
                .andExpect(jsonPath("$.shiftingMains").value(contains("Freizeit", "Kultur")))
                .andExpect(jsonPath("$.costTypeChange").doesNotExist())
                .andExpect(jsonPath("$.sourceDeleted").value(true));
        // the dry run changed nothing
        assertThat(categoryOf(a)).isEqualTo(kino);

        merge(kino, theater, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookings.count").value(2));
        assertThat(categoryOf(a)).isEqualTo(theater);
        assertThat(categoryOf(b)).isEqualTo(theater);
        assertThat(exists(kino)).isFalse();
    }

    @Test
    void subIntoItsOwnMainBecomesTheMainsOwnBookings() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, sport, "Verein");

        merge(sport, freizeit, false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shiftingMains").value(empty()));
        assertThat(categoryOf(a)).isEqualTo(freizeit);
        get("/api/bookings/" + a).andExpect(jsonPath("$.category.subcategory").doesNotExist());
    }

    @Test
    void mainIntoMainTakesTheSubsAlongAndMergesSameNameSubsIgnoringCase() throws Exception {
        long own = expense("2025-01-05", 500, giro, freizeit, "eigene");
        long film = expense("2025-01-06", 700, giro, kino, "Film");
        long verein = expense("2025-01-07", 900, giro, sport, "Verein");

        merge(freizeit, kultur, true)
                .andExpect(jsonPath("$.bookings.count").value(3))
                .andExpect(jsonPath("$.bookings.sum").value(2_100))
                .andExpect(
                        jsonPath("$.subcategories[?(@.name == 'Kino')].merged").value(contains(true)))
                .andExpect(jsonPath("$.subcategories[?(@.name == 'Kino')].targetName")
                        .value(contains("kino")))
                .andExpect(
                        jsonPath("$.subcategories[?(@.name == 'Sport')].merged").value(contains(false)));

        merge(freizeit, kultur, false).andExpect(status().isOk());
        assertThat(categoryOf(own)).isEqualTo(kultur);
        assertThat(categoryOf(film)).isEqualTo(kulturKino);
        assertThat(categoryOf(verein)).isEqualTo(sport);
        assertThat(parentOf(sport)).isEqualTo(kultur);
        assertThat(exists(freizeit)).isFalse();
        assertThat(exists(kino)).isFalse();
        get("/api/categories")
                .andExpect(jsonPath("$.expense[?(@.name == 'Kultur')].subcategories[*].name")
                        .value(contains("kino", "Sport", "Theater")));
    }

    @Test
    void mainWithoutSubsIntoASubIsAllowed() throws Exception {
        long a = expense("2025-02-01", 1_200, giro, hobby, "Modellbau");

        merge(hobby, sport, false).andExpect(status().isOk());
        assertThat(categoryOf(a)).isEqualTo(sport);
        assertThat(exists(hobby)).isFalse();
    }

    @Test
    void costTypeChangeOnMergeIsInThePreviewAndApplied() throws Exception {
        expense("2025-02-01", 1_200, giro, miete, "Miete");
        expense("2025-03-01", 1_200, giro, wohnen, "Nebenkosten");

        merge(wohnen, freizeit, true)
                .andExpect(jsonPath("$.costTypeChange.bookings").value(2))
                .andExpect(jsonPath("$.costTypeChange.from").value("fixed"))
                .andExpect(jsonPath("$.costTypeChange.to").value("variable"));
    }

    @Test
    void rejectedMergeDirectionsAre422() throws Exception {
        assertProblem(merge(freizeit, kino, true), 422, "CATEGORY_INVALID"); // target under the source
        assertProblem(merge(freizeit, theater, true), 422, "CATEGORY_INVALID"); // main with subs into a sub
        assertProblem(merge(kino, kino, true), 422, "CATEGORY_INVALID"); // source = target
        assertProblem(merge(kino, gehalt, true), 422, "CATEGORY_KIND_MISMATCH");
        assertProblem(merge(999, kino, true), 404, "CATEGORY_NOT_FOUND");
        patch("/api/categories/" + kultur, """
                {"archived": true}""").andExpect(status().isOk());
        assertProblem(merge(hobby, kultur, true), 422, "CATEGORY_ARCHIVED");
        assertProblem(merge(hobby, theater, true), 422, "CATEGORY_ARCHIVED"); // archived through its main
    }

    @Test
    void archivedSourceIsAcceptedAndItsSubsStayArchived() throws Exception {
        long alt = subcategory("Alt", "expense", hobby);
        long a = expense("2020-02-01", 1_200, giro, alt, "alt");
        long b = expense("2020-02-02", 300, giro, hobby, "alt");
        patch("/api/categories/" + hobby, """
                {"archived": true}""").andExpect(status().isOk());

        merge(hobby, freizeit, false).andExpect(status().isOk());
        assertThat(exists(hobby)).isFalse();
        assertThat(categoryOf(b)).isEqualTo(freizeit);
        assertThat(categoryOf(a)).isEqualTo(alt);
        assertThat(parentOf(alt)).isEqualTo(freizeit);
        assertThat(dsl.select(CATEGORY.ARCHIVED)
                        .from(CATEGORY)
                        .where(CATEGORY.ID.eq(alt))
                        .fetchSingle()
                        .value1())
                .isTrue();
    }

    @Test
    void incomeMergesWithinItsTree() throws Exception {
        long a = income("2025-01-31", 100_000, giro, bonus);
        merge(bonus, gehalt, false).andExpect(status().isOk());
        assertThat(categoryOf(a)).isEqualTo(gehalt);
    }

    @Test
    void mergeRepointsStandingOrdersFinancingsAndThePlannedWishlistCategory() throws Exception {
        long order = id(post("/api/standing-orders", UUID.randomUUID(), """
                {"name": "Kinoabo", "kind": "expense", "accountId": %d, "categoryId": %d, "interval": "monthly",
                 "anchorDate": "2030-01-15", "amount": 1500}""".formatted(giro, kino))
                .andExpect(status().isCreated()));
        long financing = id(post("/api/financings", UUID.randomUUID(), """
                {"name": "Beamer", "accountId": %d, "categoryId": %d, "principal": 120000, "interestRate": 0,
                 "installment": 10000, "firstDueDate": "2030-02-01"}""".formatted(giro, kino))
                .andExpect(status().isCreated()));
        put("/api/wishlist/settings", """
                {"noticeDays": 90, "longDays": 365, "plannedCategoryId": %d}""".formatted(kino)).andExpect(status().isOk());

        // a referenced category can't be deleted
        assertProblem(delete("/api/categories/" + kino), 409, "CATEGORY_IN_USE");

        merge(kino, theater, true)
                .andExpect(jsonPath("$.standingOrders").value(1))
                .andExpect(jsonPath("$.financings").value(1));
        merge(kino, theater, false).andExpect(status().isOk());

        assertThat(dsl.select(STANDING_ORDER.CATEGORY_ID)
                        .from(STANDING_ORDER)
                        .where(STANDING_ORDER.ID.eq(order))
                        .fetchSingle()
                        .value1())
                .isEqualTo(theater);
        assertThat(dsl.select(FINANCING.CATEGORY_ID)
                        .from(FINANCING)
                        .where(FINANCING.ID.eq(financing))
                        .fetchSingle()
                        .value1())
                .isEqualTo(theater);
        assertThat(dsl.select(WISHLIST_SETTINGS.PLANNED_CATEGORY_ID)
                        .from(WISHLIST_SETTINGS)
                        .fetchSingle()
                        .value1())
                .isEqualTo(theater);
    }

    @Test
    void staleGuardIs409AndChangesNothing() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, kino, "Film");
        String guard = """
                {"bookingCount": 1, "bookingSum": 1000, "standingOrders": 0, "financings": 0}""";
        expense("2025-03-02", 400, giro, kino, "Popcorn"); // captured after the preview

        assertProblem(
                post("/api/categories/" + kino + "/merge", """
                {"targetId": %d, "dryRun": false, "expected": %s}""".formatted(theater, guard)), 409, "CATEGORY_CHANGED");
        assertThat(categoryOf(a)).isEqualTo(kino);
        assertThat(exists(kino)).isTrue();

        post("/api/categories/" + kino + "/merge", """
                {"targetId": %d, "dryRun": false, "expected": %s}""".formatted(
                                theater, guard.replace("1, \"bookingSum\": 1000", "2, \"bookingSum\": 1400")))
                .andExpect(status().isOk());
        assertThat(categoryOf(a)).isEqualTo(theater);
    }

    @Test
    void closedAccountsAreRepointedToo() throws Exception {
        long alt = account("Altkonto", "checking", "private");
        long in = income("2024-01-02", 5_000, alt, gehalt);
        long out = expense("2024-01-03", 5_000, alt, kino, "alt");
        put("/api/accounts/" + alt + "/closure", """
                {"closedOn": "2024-01-31"}""").andExpect(status().isOk());

        merge(kino, theater, false).andExpect(status().isOk());
        assertThat(categoryOf(out)).isEqualTo(theater);
        reassign(List.of(in), bonus, false).andExpect(status().isOk());
        assertThat(categoryOf(in)).isEqualTo(bonus);
    }

    // --- move --------------------------------------------------------------------------------------------------------

    @Test
    void moveChangesTheParentAndWarnsAboutTheCostType() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, sport, "Verein");

        move(sport, wohnen, true)
                .andExpect(jsonPath("$.bookings.count").value(1))
                .andExpect(jsonPath("$.costTypeChange.from").value("variable"))
                .andExpect(jsonPath("$.costTypeChange.to").value("fixed"))
                .andExpect(jsonPath("$.shiftingMains").value(contains("Freizeit", "Wohnen")))
                .andExpect(jsonPath("$.sourceDeleted").value(false));
        assertThat(parentOf(sport)).isEqualTo(freizeit);

        move(sport, wohnen, false).andExpect(status().isOk());
        assertThat(parentOf(sport)).isEqualTo(wohnen);
        assertThat(categoryOf(a)).isEqualTo(sport);
        get("/api/bookings/" + a).andExpect(jsonPath("$.category.main").value("Wohnen"));
    }

    @Test
    void rejectedMovesAre422() throws Exception {
        assertProblem(move(kino, kultur, true), 422, "CATEGORY_NAME_CLASH"); // "kino" exists, case-insensitive
        assertProblem(move(freizeit, kultur, true), 422, "CATEGORY_INVALID"); // mains can't move
        assertProblem(move(sport, theater, true), 422, "CATEGORY_INVALID"); // parent must be a main
        assertProblem(move(sport, freizeit, true), 422, "CATEGORY_INVALID"); // already there
        assertProblem(move(sport, gehalt, true), 422, "CATEGORY_KIND_MISMATCH");
        patch("/api/categories/" + hobby, """
                {"archived": true}""").andExpect(status().isOk());
        assertProblem(move(sport, hobby, true), 422, "CATEGORY_ARCHIVED");
    }

    // --- re-assign ---------------------------------------------------------------------------------------------------

    @Test
    void reassignMovesTheSelectedBookingsOnly() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, freizeit, "Kino");
        long b = expense("2025-03-02", 2_000, giro, freizeit, "Kino");
        long c = expense("2025-03-03", 4_000, giro, freizeit, "Zoo");

        reassign(List.of(a, b), kino, true)
                .andExpect(jsonPath("$.bookings.count").value(2))
                .andExpect(jsonPath("$.bookings.sum").value(3_000))
                .andExpect(jsonPath("$.target.name").value("Freizeit › Kino"));
        assertThat(categoryOf(a)).isEqualTo(freizeit);

        reassign(List.of(a, b), kino, false).andExpect(status().isOk());
        assertThat(List.of(categoryOf(a), categoryOf(b), categoryOf(c))).containsExactly(kino, kino, freizeit);
    }

    @Test
    void reassignIsAllOrNothing() throws Exception {
        long a = expense("2025-03-01", 1_000, giro, freizeit, "Kino");
        long other = expense("2025-03-02", 2_000, giro, kino, "Kino");
        long transfer = transfer("2025-03-02", 2_000, giro, account("Bar", "cash", "private"));

        assertProblem(reassign(List.of(a, 9_999L), sport, false), 404, "BOOKING_NOT_FOUND");
        assertProblem(reassign(List.of(a, other), sport, false), 422, "CATEGORY_INVALID");
        assertProblem(reassign(List.of(transfer), sport, false), 422, "CATEGORY_INVALID");
        assertProblem(reassign(List.of(a), gehalt, false), 422, "CATEGORY_KIND_MISMATCH");
        assertProblem(reassign(List.of(a), freizeit, false), 422, "CATEGORY_INVALID");
        assertProblem(post("/api/bookings/reassign-category", """
                {"bookingIds": [], "targetCategoryId": %d, "dryRun": false}""".formatted(sport)), 400, "VALIDATION");
        assertThat(categoryOf(a)).isEqualTo(freizeit);
        assertThat(categoryOf(other)).isEqualTo(kino);
    }

    @Test
    void exactCategoryListsOnlyTheMainsOwnBookings() throws Exception {
        long own = expense("2025-03-01", 1_000, giro, freizeit, "eigene");
        expense("2025-03-02", 2_000, giro, kino, "Film");

        get("/api/bookings?categoryId=" + freizeit)
                .andExpect(jsonPath("$.items.length()").value(2));
        get("/api/bookings?exactCategory=true&categoryId=" + freizeit)
                .andExpect(jsonPath("$.items[*].id").value(contains((int) own)));
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private org.springframework.test.web.servlet.ResultActions merge(long source, long target, boolean dryRun)
            throws Exception {
        return post("/api/categories/" + source + "/merge", """
                {"targetId": %d, "dryRun": %s}""".formatted(target, dryRun));
    }

    private org.springframework.test.web.servlet.ResultActions move(long source, long parent, boolean dryRun)
            throws Exception {
        return post("/api/categories/" + source + "/move", """
                {"parentId": %d, "dryRun": %s}""".formatted(parent, dryRun));
    }

    private org.springframework.test.web.servlet.ResultActions reassign(List<Long> ids, long target, boolean dryRun)
            throws Exception {
        return post("/api/bookings/reassign-category", """
                {"bookingIds": [%s], "targetCategoryId": %d, "dryRun": %s}""".formatted(
                        ids.stream().map(String::valueOf).collect(Collectors.joining(",")), target, dryRun));
    }

    private Long categoryOf(long bookingId) {
        return dsl.select(BOOKING.CATEGORY_ID)
                .from(BOOKING)
                .where(BOOKING.ID.eq(bookingId))
                .fetchSingle()
                .value1();
    }

    private Long parentOf(long categoryId) {
        return dsl.select(CATEGORY.PARENT_ID)
                .from(CATEGORY)
                .where(CATEGORY.ID.eq(categoryId))
                .fetchSingle()
                .value1();
    }

    private boolean exists(long categoryId) {
        return dsl.fetchExists(CATEGORY, CATEGORY.ID.eq(categoryId));
    }
}
