package financeflow.reporting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The planned wishlist line in the expenses view (WP-48): only current year, private scope, with a category and a
 * positive sum; totals = bookings + planned exactly; switchable with {@code includePlanned}.
 */
class PlannedWishlistReportIT extends ApiTestSupport {

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Berlin"));
    private static final int YEAR = TODAY.getYear();
    private static final int MONTH = TODAY.getMonthValue();
    private static final String URL = "/api/reports/expense/" + YEAR + "?scope=private";

    private long sonstiges;
    private long kleinkram;
    private long rad;

    @BeforeEach
    void seed() throws Exception {
        long giro = account("Girokonto", "checking", "private");
        long firma = account("Firma", "checking", "business");
        long wohnen = expenseCategory("Wohnen", "fixed");
        sonstiges = expenseCategory("Sonstiges", "variable");
        kleinkram = subcategory("Kleinkram", "expense", sonstiges);
        expense(TODAY.toString(), 1_000, giro, kleinkram, "Kram");
        expense(TODAY.toString(), 50_000, giro, wohnen, "Miete");
        expense(TODAY.withDayOfMonth(1).minusMonths(MONTH == 1 ? 0 : 1).toString(), 700, giro, kleinkram, "früher");
        expense(TODAY.toString(), 9_000, firma, kleinkram, "Büro");

        rad = id(post("/api/wishlist/items", """
                {"name": "Rad", "price": 20000, "expectedPrice": 15000, "priority": "high"}""").andExpect(status().isCreated()));
        post("/api/wishlist/items", """
                {"name": "Buch", "price": 5000, "excludeFromExpenses": true}""").andExpect(status().isCreated());
        long tasse = id(post("/api/wishlist/items", """
                {"name": "Tasse", "price": 3000}""").andExpect(status().isCreated()));
        post("/api/wishlist/items/" + tasse + "/buy", "{}").andExpect(status().isOk());
        settings(kleinkram);
    }

    private void settings(Long categoryId) throws Exception {
        put("/api/wishlist/settings", """
                {"noticeDays": 90, "longDays": 365%s}""".formatted(categoryId == null ? "" : ", \"plannedCategoryId\": " + categoryId))
                .andExpect(status().isOk());
    }

    @Test
    void plannedRowIsTheLastRowOfTheMainCategoryInTheCurrentMonth() throws Exception {
        int m = MONTH - 1;
        get(URL).andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[1].costType").value("variable"))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[*].name")
                        .value(contains("Kleinkram", "Wunschliste (geplant)")))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[1].planned").value(true))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[1].categoryId").value(kleinkram))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[1].amounts.months[" + m + "]")
                        .value(15_000))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[1].amounts.year").value(15_000))
                .andExpect(jsonPath("$.groups[1].mains[0].rows[0].planned").doesNotExist())
                .andExpect(jsonPath("$.planned.categoryId").value(kleinkram))
                .andExpect(jsonPath("$.planned.mainCategoryId").value(sonstiges))
                .andExpect(jsonPath("$.planned.costType").value("variable"))
                .andExpect(jsonPath("$.planned.month").value(MONTH))
                .andExpect(jsonPath("$.planned.amount").value(15_000))
                // drill-down of the planned cell: the counted wishes (not the excluded or bought ones)
                .andExpect(jsonPath("$.planned.items[*].id").value(contains((int) rad)))
                .andExpect(jsonPath("$.planned.items[0].name").value("Rad"))
                .andExpect(jsonPath("$.planned.items[0].countedPrice").value(15_000));
    }

    @Test
    void totalsAreBookingsPlusPlannedExactly() throws Exception {
        String with = body(get(URL));
        String without = body(get(URL + "&includePlanned=false"));
        assertThat(without).doesNotContain("\"planned\"").doesNotContain("Wunschliste");

        for (String path : List.of("$.total", "$.groups[1].subtotal", "$.groups[1].mains[0].subtotal")) {
            Map<String, Object> a = JsonPath.read(with, path);
            Map<String, Object> b = JsonPath.read(without, path);
            List<Integer> monthsWith = cast(a.get("months"));
            List<Integer> monthsWithout = cast(b.get("months"));
            for (int i = 0; i < 12; i++) {
                int expected = monthsWithout.get(i) + (i == MONTH - 1 ? 15_000 : 0);
                assertThat(monthsWith.get(i)).as("%s month %d", path, i + 1).isEqualTo(expected);
            }
            assertThat(((Number) a.get("year")).longValue()).isEqualTo(((Number) b.get("year")).longValue() + 15_000);
        }
        // the fixed group isn't touched
        assertThat(JsonPath.<Object>read(with, "$.groups[0].subtotal"))
                .isEqualTo(JsonPath.read(without, "$.groups[0].subtotal"));

        // without the line every value is a sum of bookings: the drill-down of the total adds up to it
        List<Integer> bookings =
                JsonPath.read(body(get("/api/reports/expense/" + YEAR + "/bookings?scope=private")), "$[*].amount");
        assertThat(bookings.stream().mapToLong(Integer::longValue).sum())
                .isEqualTo(((Number) JsonPath.read(without, "$.total.year")).longValue());
    }

    @Test
    void neverInBusinessIncomeOrOtherYears() throws Exception {
        get("/api/reports/expense/" + YEAR + "?scope=business")
                .andExpect(jsonPath("$.planned").doesNotExist())
                .andExpect(jsonPath("$.total.year").value(9_000));
        get("/api/reports/income/" + YEAR + "?scope=private")
                .andExpect(jsonPath("$.planned").doesNotExist());
        get("/api/reports/expense/" + (YEAR - 1) + "?scope=private")
                .andExpect(jsonPath("$.planned").doesNotExist())
                .andExpect(jsonPath("$.total.year").value(0));
    }

    @Test
    void noLineWithoutCategoryOrWithoutAnyCountedWish() throws Exception {
        settings(null);
        get(URL).andExpect(jsonPath("$.planned").doesNotExist());

        settings(kleinkram);
        post("/api/wishlist/items/" + rad + "/drop", "{}").andExpect(status().isOk());
        get(URL).andExpect(jsonPath("$.planned").doesNotExist());
    }

    @Test
    void anArchivedMainWithoutBookingsShowsUpWithTheLine() throws Exception {
        long alt = expenseCategory("Alt", "fixed");
        patch("/api/categories/" + alt, """
                {"archived": true}""").andExpect(status().isOk());
        settings(alt);

        get(URL).andExpect(jsonPath("$.groups[0].mains[*].name").value(contains("Alt", "Wohnen")))
                .andExpect(jsonPath("$.groups[0].mains[0].archived").value(true))
                .andExpect(jsonPath("$.groups[0].mains[0].rows[*].planned").value(contains(true)))
                .andExpect(jsonPath("$.groups[0].mains[0].subtotal.year").value(15_000))
                .andExpect(jsonPath("$.planned.costType").value("fixed"));
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> cast(Object value) {
        return (List<Integer>) value;
    }
}
