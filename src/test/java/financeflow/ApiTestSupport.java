package financeflow;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Base for the API integration tests (WP-27): the whole app with a real PostgreSQL, requests through MockMvc against
 * the contract ({@code api/openapi.yaml}). Every test starts with an empty ledger and wishlist (default settings), and
 * with capture switched on (WP-53).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestConfiguration.class)
public abstract class ApiTestSupport {

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected DSLContext dsl;

    @BeforeEach
    void emptyLedger() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        dsl.execute("INSERT INTO wishlist_settings DEFAULT VALUES"); // the one row the migration creates
        dsl.execute("INSERT INTO car_comparison_settings DEFAULT VALUES"); // likewise (WP-47)
        captureOnSince("2000-01-01"); // the tests before WP-53 capture; the off state has its own tests
    }

    /** Capture switched on since {@code day} (WP-53), straight in the table. */
    protected void captureOnSince(String day) {
        dsl.execute("UPDATE capture_setting SET enabled = true, enabled_since = DATE '" + day + "'");
    }

    /** Capture switched off (WP-53), the default of a new installation. */
    protected void captureOff() {
        dsl.execute("UPDATE capture_setting SET enabled = false, enabled_since = NULL");
    }

    protected ResultActions get(String url) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(url));
    }

    protected ResultActions post(String url, String json) throws Exception {
        return mvc.perform(withJson(MockMvcRequestBuilders.post(url), json));
    }

    /** POST with an {@code Idempotency-Key} header (capture, balance corrections). */
    protected ResultActions post(String url, UUID key, String json) throws Exception {
        return mvc.perform(withJson(MockMvcRequestBuilders.post(url), json).header("Idempotency-Key", key.toString()));
    }

    protected ResultActions put(String url, String json) throws Exception {
        return mvc.perform(withJson(MockMvcRequestBuilders.put(url), json));
    }

    protected ResultActions patch(String url, String json) throws Exception {
        return mvc.perform(withJson(MockMvcRequestBuilders.patch(url), json));
    }

    protected ResultActions delete(String url) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.delete(url));
    }

    /** Asserts a Problem Details response (RFC 9457) with the contract's {@code code}. */
    protected static ResultActions assertProblem(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").isString())
                .andExpect(jsonPath("$.title").isString())
                .andExpect(jsonPath("$.detail").isString())
                .andExpect(jsonPath("$.instance").isString());
    }

    protected static long id(ResultActions result) throws Exception {
        return ((Number) JsonPath.read(body(result), "$.id")).longValue();
    }

    protected static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    // --- setup through the API ---------------------------------------------------------------------------------------

    protected long account(String name, String kind, String scope) throws Exception {
        return id(post("/api/accounts", """
                {"name": "%s", "kind": "%s", "scope": "%s"}""".formatted(name, kind, scope)).andExpect(status().isCreated()));
    }

    protected long subAccount(String name, long parentId) throws Exception {
        return id(post("/api/accounts", """
                {"name": "%s", "kind": "savings", "scope": "private", "parentId": %d}""".formatted(name, parentId)).andExpect(status().isCreated()));
    }

    protected long expenseCategory(String name, String costType) throws Exception {
        return id(post("/api/categories", """
                {"name": "%s", "kind": "expense", "costType": "%s"}""".formatted(name, costType)).andExpect(status().isCreated()));
    }

    protected long incomeCategory(String name) throws Exception {
        return id(post("/api/categories", """
                {"name": "%s", "kind": "income"}""".formatted(name)).andExpect(status().isCreated()));
    }

    protected long subcategory(String name, String kind, long parentId) throws Exception {
        return id(post("/api/categories", """
                {"name": "%s", "kind": "%s", "parentId": %d}""".formatted(name, kind, parentId)).andExpect(status().isCreated()));
    }

    protected long expense(String date, long cents, long accountId, long categoryId, String note) throws Exception {
        return id(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "%s", "amount": %d, "accountId": %d, "categoryId": %d, "note": "%s"}""".formatted(date, cents, accountId, categoryId, note))
                .andExpect(status().isCreated()));
    }

    protected long income(String date, long cents, long accountId, long categoryId) throws Exception {
        return id(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "income", "date": "%s", "amount": %d, "accountId": %d, "categoryId": %d}""".formatted(date, cents, accountId, categoryId))
                .andExpect(status().isCreated()));
    }

    protected long transfer(String date, long cents, long fromId, long toId) throws Exception {
        return id(post("/api/bookings", UUID.randomUUID(), """
                {"kind": "transfer", "date": "%s", "amount": %d, "accountId": %d, "toAccountId": %d}""".formatted(date, cents, fromId, toId))
                .andExpect(status().isCreated()));
    }

    private static MockHttpServletRequestBuilder withJson(MockHttpServletRequestBuilder request, String json) {
        return request.contentType(MediaType.APPLICATION_JSON).content(json);
    }
}
