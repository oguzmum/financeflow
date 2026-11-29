package financeflow.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code /export} (WP-38, FR-X-4): JSON and CSV carry the same data, and the export is enough to rebuild everything
 * in an empty instance (round trip: export → empty the ledger → insert the export → export again → identical).
 */
class ExportApiIT extends ApiTestSupport {

    private static final String TRICKY_NOTE = "Brot; \"Bio\"\nund Butter";

    @Autowired
    private ObjectMapper json;

    @BeforeEach
    void seed() throws Exception {
        long giro = account("Girokonto", "checking", "private");
        long tagesgeld = subAccount("Tagesgeld", giro);
        long firma = account("Firma", "checking", "business");
        long alt = account("Altkonto", "cash", "private");
        put("/api/accounts/" + alt + "/closure", """
                {"closedOn": "2024-12-31"}""").andExpect(status().isOk());

        long wohnen = expenseCategory("Wohnen", "fixed");
        long miete = subcategory("Miete", "expense", wohnen);
        long essen = expenseCategory("Essen", "variable");
        long gehalt = incomeCategory("Gehalt");
        long zeitschrift = expenseCategory("Zeitschrift", "fixed");
        expense("2024-03-01", 499, giro, zeitschrift, "Abo");
        patch("/api/categories/" + zeitschrift, """
                {"archived": true}""").andExpect(status().isOk());

        income("2025-01-28", 250_000, giro, gehalt);
        expense("2025-02-01", 80_000, giro, miete, "Miete Februar");
        post("/api/bookings", UUID.randomUUID(), """
                {"kind": "expense", "date": "2025-02-03", "amount": 1234, "accountId": %d, "categoryId": %d,
                 "note": %s, "description": "Wochenmarkt"}""".formatted(giro, essen, json.writeValueAsString(TRICKY_NOTE)))
                .andExpect(status().isCreated());
        transfer("2025-02-05", 50_000, giro, tagesgeld);
        income("2025-03-10", 120_000, firma, gehalt);
        post("/api/accounts/" + giro + "/balance-corrections", UUID.randomUUID(), """
                {"date": "2025-03-31", "realBalance": 100000, "note": "Kontoauszug"}""")
                .andExpect(status().isOk());

        // Wishlist (WP-48): every status, optional fields, the settings with a planned category
        post("/api/wishlist/items", """
                {"name": "Fahrrad", "price": 120000, "expectedPrice": 90000, "addedOn": "2025-06-01",
                 "reason": "Pendeln", "priority": "high", "url": "https://example.org/rad",
                 "note": %s}""".formatted(json.writeValueAsString(TRICKY_NOTE)))
                .andExpect(status().isCreated());
        long lampe = id(post("/api/wishlist/items", """
                {"name": "Lampe", "price": 4999, "addedOn": "2025-01-10", "excludeFromExpenses": true}"""));
        post("/api/wishlist/items/" + lampe + "/buy", """
                {"paidPrice": 3999, "closedOn": "2025-02-01"}""").andExpect(status().isOk());
        long tasse = id(post("/api/wishlist/items", """
                {"name": "Tasse", "price": 1500, "addedOn": "2025-01-10", "priority": "low"}"""));
        post("/api/wishlist/items/" + tasse + "/drop", """
                {"closedOn": "2025-03-01", "dropReason": "brauche ich nicht"}""").andExpect(status().isOk());
        put("/api/wishlist/settings", """
                {"noticeDays": 30, "longDays": 200, "plannedCategoryId": %d}""".formatted(essen)).andExpect(status().isOk());
    }

    @Test
    void jsonHoldsEverythingParentsFirst() throws Exception {
        get("/api/export/json")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.formatVersion").value(2))
                .andExpect(jsonPath("$.exportedAt").isString())
                .andExpect(jsonPath("$.accounts.length()").value(4))
                .andExpect(jsonPath("$.accounts[3].name").value("Tagesgeld"))
                .andExpect(jsonPath("$.accounts[3].parentId").isNumber())
                .andExpect(
                        jsonPath("$.accounts[?(@.name == 'Altkonto')].closedOn").value("2024-12-31"))
                .andExpect(jsonPath("$.categories.length()").value(5))
                .andExpect(jsonPath("$.categories[4].name").value("Miete"))
                .andExpect(
                        jsonPath("$.categories[?(@.name == 'Wohnen')].costType").value("fixed"))
                .andExpect(jsonPath("$.categories[?(@.name == 'Zeitschrift')].archived")
                        .value(true))
                .andExpect(jsonPath("$.bookings.length()").value(7))
                .andExpect(jsonPath("$.bookings[0].date").value("2024-03-01"))
                .andExpect(jsonPath("$.bookings[?(@.kind == 'transfer')].toAccountId")
                        .isNotEmpty())
                .andExpect(jsonPath("$.bookings[?(@.kind == 'correction')].direction")
                        .value("decrease"))
                .andExpect(
                        jsonPath("$.bookings[?(@.kind == 'correction')].amount").value(18_267))
                .andExpect(jsonPath("$.bookings[?(@.amount == 1234)].note").value(TRICKY_NOTE))
                .andExpect(jsonPath("$.wishItems.length()").value(3))
                .andExpect(jsonPath("$.wishItems[0].expectedPrice").value(90_000))
                .andExpect(jsonPath("$.wishItems[0].note").value(TRICKY_NOTE))
                .andExpect(jsonPath("$.wishItems[1].status").value("bought"))
                .andExpect(jsonPath("$.wishItems[1].paidPrice").value(3_999))
                .andExpect(jsonPath("$.wishItems[1].excludeFromExpenses").value(true))
                .andExpect(jsonPath("$.wishItems[2].dropReason").value("brauche ich nicht"))
                .andExpect(jsonPath("$.wishlistSettings.noticeDays").value(30))
                .andExpect(jsonPath("$.wishlistSettings.plannedCategoryId").isNumber());
    }

    @Test
    void csvHoldsTheSameDataForGermanExcel() throws Exception {
        JsonNode export = exportJson();
        byte[] zip = get("/api/export/csv")
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        Map<String, byte[]> files = unzip(zip);
        assertThat(files)
                .containsOnlyKeys(
                        CsvExport.ACCOUNTS,
                        CsvExport.CATEGORIES,
                        CsvExport.BOOKINGS,
                        CsvExport.WISH_ITEMS,
                        CsvExport.WISHLIST_SETTINGS);

        byte[] bookings = files.get(CsvExport.BOOKINGS);
        assertThat(bookings).startsWith(0xEF, 0xBB, 0xBF);
        String text = new String(bookings, StandardCharsets.UTF_8);
        assertThat(text)
                .contains("\r\n")
                .contains("2025;")
                .contains(";2500,00;")
                .doesNotContain("2.500");

        for (var file : List.of(
                Map.entry(CsvExport.ACCOUNTS, "accounts"),
                Map.entry(CsvExport.CATEGORIES, "categories"),
                Map.entry(CsvExport.BOOKINGS, "bookings"),
                Map.entry(CsvExport.WISH_ITEMS, "wishItems"),
                Map.entry(CsvExport.WISHLIST_SETTINGS, "wishlistSettings"))) {
            List<List<String>> rows = parse(new String(files.get(file.getKey()), StandardCharsets.UTF_8));
            List<String> header = rows.getFirst();
            assertThat(header).isEqualTo(CsvExport.header(file.getKey()));
            JsonNode node = export.get(file.getValue());
            JsonNode items = node.isArray() ? node : json.createArrayNode().add(node);
            assertThat(rows).hasSize(items.size() + 1);
            for (int i = 0; i < items.size(); i++) {
                assertThat(fromCsv(header, rows.get(i + 1)))
                        .as("%s row %d", file.getKey(), i + 1)
                        .isEqualTo(normalized(items.get(i)));
            }
        }
    }

    @Test
    void exportIsEnoughToRebuildEverything() throws Exception {
        JsonNode before = exportJson();
        String balancesBefore = body(get("/api/accounts"));
        String reportBefore = body(get("/api/reports/expense/2025?scope=private"));

        dsl.execute(
                "TRUNCATE financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        rebuild(before);

        JsonNode after = exportJson();
        ((ObjectNode) before).remove("exportedAt");
        ((ObjectNode) after).remove("exportedAt");
        assertThat(after).isEqualTo(before);
        assertThat(body(get("/api/accounts"))).isEqualTo(balancesBefore);
        assertThat(body(get("/api/reports/expense/2025?scope=private"))).isEqualTo(reportBefore);

        // New rows continue after the imported IDs
        long next = account("Neu", "cash", "private");
        assertThat(next).isGreaterThan(before.get("accounts").size());
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private JsonNode exportJson() throws Exception {
        return json.readTree(body(get("/api/export/json").andExpect(status().isOk())));
    }

    /** What docs/export/export-format.md describes: insert in file order with the exported IDs, then move the sequences. */
    private void rebuild(JsonNode export) {
        for (JsonNode a : export.get("accounts")) {
            dsl.execute(
                    """
                    INSERT INTO account (id, name, kind, scope, parent_id, is_top_level, parent_is_top, closed_on,
                                         created_at, updated_at)
                    OVERRIDING SYSTEM VALUE VALUES (?, ?, ?, ?, ?, ?, ?, ?::date, ?::timestamptz, ?::timestamptz)""",
                    a.get("id").asLong(),
                    a.get("name").asString(),
                    a.get("kind").asString(),
                    a.get("scope").asString(),
                    longOrNull(a, "parentId"),
                    !a.has("parentId"),
                    a.has("parentId") ? true : null,
                    a.has("closedOn") ? LocalDate.parse(a.get("closedOn").asString()) : null,
                    OffsetDateTime.parse(a.get("createdAt").asString()),
                    OffsetDateTime.parse(a.get("updatedAt").asString()));
        }
        for (JsonNode c : export.get("categories")) {
            dsl.execute(
                    """
                    INSERT INTO category (id, name, kind, parent_id, is_main, parent_is_main, cost_type, archived,
                                          created_at, updated_at)
                    OVERRIDING SYSTEM VALUE VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz)""",
                    c.get("id").asLong(),
                    c.get("name").asString(),
                    c.get("kind").asString(),
                    longOrNull(c, "parentId"),
                    !c.has("parentId"),
                    c.has("parentId") ? true : null,
                    textOrNull(c, "costType"),
                    c.get("archived").asBoolean(),
                    OffsetDateTime.parse(c.get("createdAt").asString()),
                    OffsetDateTime.parse(c.get("updatedAt").asString()));
        }
        for (JsonNode b : export.get("bookings")) {
            dsl.execute(
                    """
                    INSERT INTO booking (id, kind, booking_date, amount, account_id, to_account_id, category_id,
                                         direction, note, description, created_at, updated_at)
                    OVERRIDING SYSTEM VALUE VALUES (?, ?, ?::date, ?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?::timestamptz)""",
                    b.get("id").asLong(),
                    b.get("kind").asString(),
                    LocalDate.parse(b.get("date").asString()),
                    b.get("amount").asLong(),
                    b.get("accountId").asLong(),
                    longOrNull(b, "toAccountId"),
                    longOrNull(b, "categoryId"),
                    textOrNull(b, "direction"),
                    textOrNull(b, "note"),
                    textOrNull(b, "description"),
                    OffsetDateTime.parse(b.get("createdAt").asString()),
                    OffsetDateTime.parse(b.get("updatedAt").asString()));
        }
        for (JsonNode w : export.get("wishItems")) {
            dsl.execute(
                    """
                    INSERT INTO wish_item (id, name, price, expected_price, added_on, reason, priority, url, note,
                                           exclude_from_expenses, status, closed_on, paid_price, drop_reason,
                                           created_at, updated_at)
                    OVERRIDING SYSTEM VALUE VALUES (?, ?, ?, ?, ?::date, ?, ?, ?, ?, ?, ?, ?::date, ?, ?,
                                                    ?::timestamptz, ?::timestamptz)""",
                    w.get("id").asLong(),
                    w.get("name").asString(),
                    w.get("price").asLong(),
                    longOrNull(w, "expectedPrice"),
                    LocalDate.parse(w.get("addedOn").asString()),
                    textOrNull(w, "reason"),
                    w.get("priority").asString(),
                    textOrNull(w, "url"),
                    textOrNull(w, "note"),
                    w.get("excludeFromExpenses").asBoolean(),
                    w.get("status").asString(),
                    w.has("closedOn") ? LocalDate.parse(w.get("closedOn").asString()) : null,
                    longOrNull(w, "paidPrice"),
                    textOrNull(w, "dropReason"),
                    OffsetDateTime.parse(w.get("createdAt").asString()),
                    OffsetDateTime.parse(w.get("updatedAt").asString()));
        }
        JsonNode settings = export.get("wishlistSettings");
        dsl.execute(
                """
                INSERT INTO wishlist_settings (id, notice_days, long_days, planned_category_id, updated_at)
                VALUES (1, ?, ?, ?, ?::timestamptz)""",
                settings.get("noticeDays").asInt(),
                settings.get("longDays").asInt(),
                longOrNull(settings, "plannedCategoryId"),
                OffsetDateTime.parse(settings.get("updatedAt").asString()));
        for (String table : List.of("account", "category", "booking", "wish_item")) {
            dsl.execute("SELECT setval(pg_get_serial_sequence('%1$s', 'id'), coalesce(max(id), 0) + 1, false) FROM %1$s"
                    .formatted(table));
        }
    }

    private static Long longOrNull(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asLong() : null;
    }

    private static String textOrNull(JsonNode node, String field) {
        return node.has(field) ? node.get(field).asString() : null;
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                files.put(entry.getName(), in.readAllBytes());
            }
        }
        return files;
    }

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu");

    /** A CSV row as the JSON values it stands for: cents from "1234,56", ISO dates from "TT.MM.JJJJ". */
    private static Map<String, String> fromCsv(List<String> header, List<String> row) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i);
            String value = row.get(i);
            if (value.isEmpty()) continue;
            values.put(
                    name,
                    switch (name) {
                        case "amount", "price", "expectedPrice", "paidPrice" ->
                            new BigDecimal(value.replace(',', '.'))
                                    .movePointRight(2)
                                    .toBigIntegerExact()
                                    .toString();
                        case "date", "closedOn", "addedOn" ->
                            LocalDate.parse(value, GERMAN_DATE).toString();
                        case "createdAt", "updatedAt" ->
                            OffsetDateTime.parse(value).toInstant().toString();
                        default -> value;
                    });
        }
        return values;
    }

    private static Map<String, String> normalized(JsonNode item) {
        Map<String, String> values = new LinkedHashMap<>();
        for (var entry : item.properties()) {
            String name = entry.getKey();
            String value = entry.getValue().asString();
            values.put(
                    name,
                    name.endsWith("At")
                            ? OffsetDateTime.parse(value).toInstant().toString()
                            : value);
        }
        return values;
    }

    /** RFC 4180 with ";" (only for files written by CsvExport). */
    private static List<List<String>> parse(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        var field = new StringBuilder();
        boolean quoted = false;
        String text = csv.startsWith("﻿") ? csv.substring(1) : csv;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ';') {
                row.add(field.toString());
                field.setLength(0);
            } else if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
                i++;
            } else {
                field.append(ch);
            }
        }
        return rows;
    }
}
