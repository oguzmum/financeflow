package financeflow.planning.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** {@code /car-costs} (WP-47) against the contract, with the database's {@code CHECK}s. */
class CarCostsApiIT extends ApiTestSupport {

    /** 30.000 €, 6,0 l at 1,80 €/l, 1.200 € running costs per year; acquisition and extras per test. */
    private static String car(String acquisition, String extra) {
        return """
                {"make": "VW", "model": "Golf", "variant": "GTI", "dealer": "Autohaus Nord", "condition": "new",
                 "price": 3000000, "drive": "combustion", "fuelConsumption": 6.0, "tankLiters": 50, "powerHp": 245,
                 "insurancePerYear": 60000, "taxPerYear": 12000, "maintenancePerYear": 48000,
                 "acquisition": %s %s}""".formatted(acquisition, extra);
    }

    private static final String STANDARD = """
            {"kind": "standard"}""";

    private static final String CASH_SETTINGS = """
            {"kmPerYear": 15000, "holdingMonths": 72, "fuelPrice": 1.8, "electricityPrice": 0.35, "opportunityRate": 0,
             "defaultAcquisition": "cash", "defaultDownPaymentPermille": 200, "defaultInterestRate": 3.99,
             "defaultTermMonths": 48, "defaultBalloonPermille": 350, "defaultResalePermille": 400}""";

    @Test
    void defaultSettingsFromTheMigration() throws Exception {
        get("/api/car-costs/settings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kmPerYear").value(15000))
                .andExpect(jsonPath("$.holdingMonths").value(72))
                .andExpect(jsonPath("$.fuelPrice").value(1.8))
                .andExpect(jsonPath("$.defaultAcquisition").value("financing"))
                .andExpect(jsonPath("$.defaultDownPaymentPermille").value(200))
                .andExpect(jsonPath("$.defaultInterestRate").value(3.99))
                .andExpect(jsonPath("$.standardTerms").value("Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate"));
    }

    @Test
    void standardCarIsRecalculatedWhenTheSettingsChange() throws Exception {
        long id = id(post("/api/car-costs/candidates", car(STANDARD, "")).andExpect(status().isCreated()));

        get("/api/car-costs/candidates")
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].data.make").value("VW"))
                .andExpect(jsonPath("$[0].data.archived").value(false))
                .andExpect(jsonPath("$[0].keyFigures.acquisitionUsed").value("financing"))
                .andExpect(jsonPath("$[0].keyFigures.standard").value(true))
                .andExpect(jsonPath("$[0].keyFigures.rangeFuelKm").value(833))
                .andExpect(jsonPath("$[0].keyFigures.hints[0]")
                        .value("Laufzeit ≠ Haltedauer: Zinsen der ganzen Laufzeit eingerechnet"));

        put("/api/car-costs/settings", CASH_SETTINGS)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.standardTerms").value("Standard: bar, Restwert 40 %"));

        // cash: (30.000 − 12.000) / 72 = 250,00 + 135,00 energy + 100,00 fixed
        get("/api/car-costs/candidates")
                .andExpect(jsonPath("$[0].keyFigures.acquisitionUsed").value("cash"))
                .andExpect(jsonPath("$[0].keyFigures.fullCostPerMonth").value(48500))
                .andExpect(jsonPath("$[0].keyFigures.fromAccountPerMonth").value(23500))
                .andExpect(jsonPath("$[0].keyFigures.costPerKm").value(39))
                .andExpect(jsonPath("$[0].keyFigures.months").value(72));
    }

    @Test
    void invalidStandardIsRejected() throws Exception {
        String bad = CASH_SETTINGS.replace("\"cash\"", "\"financing\"").replace("350", "800");

        put("/api/car-costs/settings", bad)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.errors[0].field").value("defaultBalloonPermille"));
    }

    @Test
    void createGetUpdateArchiveDelete() throws Exception {
        String financing = """
                {"kind": "financing", "downPayment": 500000, "interestRate": 3.99, "termMonths": 48, "balloon": 0,
                 "resaleValue": 1500000, "specialPayment": 99}""";
        String extras = """
                , "costItems": [{"name": "Stellplatz", "amountPerYear": 60000}], "note": "  Probefahrt  "
                """;
        String created = body(post("/api/car-costs/candidates", car(financing, extras))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.acquisition.kind").value("financing"))
                .andExpect(jsonPath("$.data.acquisition.specialPayment").doesNotExist()) // other kinds ignored
                .andExpect(jsonPath("$.data.note").value("Probefahrt"))
                .andExpect(jsonPath("$.keyFigures.standard").value(false)));
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();

        get("/api/car-costs/candidates/" + id)
                .andExpect(jsonPath("$.data.costItems[0].name").value("Stellplatz"))
                .andExpect(jsonPath("$.keyFigures.fromAccountPerMonth")
                        .value(56436 + 23500 + 5000)); // rate + running + Stellplatz

        put("/api/car-costs/candidates/" + id, car(STANDARD, ", \"archived\": true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.costItems", hasSize(0)))
                .andExpect(jsonPath("$.data.archived").value(true));
        get("/api/car-costs/candidates").andExpect(jsonPath("$", hasSize(0)));
        get("/api/car-costs/candidates?archived=true").andExpect(jsonPath("$", hasSize(1)));

        delete("/api/car-costs/candidates/" + id).andExpect(status().isNoContent());
        assertProblem(get("/api/car-costs/candidates/" + id), 404, "CAR_NOT_FOUND");
        assertProblem(delete("/api/car-costs/candidates/" + id), 404, "CAR_NOT_FOUND");
    }

    @Test
    void fieldMessagesOnValidation() throws Exception {
        assertProblem(post("/api/car-costs/candidates", car(STANDARD, "").replace("\"VW\"", "\"\"")), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("make"));
        String lowRate = """
                {"kind": "financing", "downPayment": 500000, "interestRate": 3.99, "termMonths": 48, "balloon": 0,
                 "installmentOverride": 6650}""";
        post("/api/car-costs/candidates", car(lowRate, ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("acquisition.installmentOverride"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("Rate deckt die Zinsen nicht")));
        String balloon = """
                {"kind": "financing", "downPayment": 500000, "interestRate": 3.99, "termMonths": 48,
                 "balloon": 2500000}""";
        post("/api/car-costs/candidates", car(balloon, ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("acquisition.balloon"));
        String down = """
                {"kind": "financing", "downPayment": 3000001, "interestRate": 3.99, "termMonths": 48, "balloon": 0}""";
        post("/api/car-costs/candidates", car(down, ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("acquisition.downPayment"));
        String eleven = IntStream.range(0, 11)
                .mapToObj(i -> "{\"name\": \"Posten %d\", \"amountPerYear\": 100}".formatted(i))
                .collect(Collectors.joining(",", ", \"costItems\": [", "]"));
        post("/api/car-costs/candidates", car(STANDARD, eleven))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("costItems"));
        get("/api/car-costs/candidates").andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void customFieldsAndTheirValues() throws Exception {
        String fields = body(put("/api/car-costs/fields", """
                {"fields": [{"name": "Anhängelast", "kind": "number", "unit": "kg"}, {"name": "Farbe", "kind": "text"}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fields[*].name").value(contains("Anhängelast", "Farbe"))));
        int load = JsonPath.read(fields, "$.fields[0].id");
        int color = JsonPath.read(fields, "$.fields[1].id");
        String values = """
                , "customValues": [{"fieldId": %d, "numberValue": 1500}, {"fieldId": %d, "textValue": "Blau"}]""".formatted(load, color);
        long id = id(post("/api/car-costs/candidates", car(STANDARD, values)).andExpect(status().isCreated()));

        get("/api/car-costs/fields")
                .andExpect(jsonPath("$.fields[0].usedBy").value(1))
                .andExpect(jsonPath("$.fields[1].usedBy").value(1));
        put("/api/car-costs/fields", """
                {"fields": [{"name": "Farbe", "kind": "text"}, {"name": "farbe", "kind": "text"}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("fields[1].name"));

        // keep only "Farbe" (renamed): the values of "Anhängelast" are deleted with it
        put("/api/car-costs/fields", """
                {"fields": [{"id": %d, "name": "Lackfarbe", "kind": "text"}]}""".formatted(color))
                .andExpect(jsonPath("$.fields", hasSize(1)))
                .andExpect(jsonPath("$.fields[0].usedBy").value(1));
        get("/api/car-costs/candidates/" + id)
                .andExpect(jsonPath("$.data.customValues", hasSize(1)))
                .andExpect(jsonPath("$.data.customValues[0].textValue").value("Blau"));
        assertThat(dsl.fetchCount(dsl.selectFrom("car_custom_value"))).isEqualTo(1);

        String tooMany = IntStream.range(0, 21)
                .mapToObj(i -> "{\"name\": \"Feld %d\", \"kind\": \"text\"}".formatted(i))
                .collect(Collectors.joining(",", "{\"fields\": [", "]}"));
        put("/api/car-costs/fields", tooMany)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("fields"));
    }

    @Test
    void duplicateAndCompare() throws Exception {
        long golf = id(post("/api/car-costs/candidates", car(STANDARD, "")).andExpect(status().isCreated()));
        String leasing = """
                {"kind": "leasing", "specialPayment": 300000, "monthlyRate": 29900, "termMonths": 36,
                 "kmLimitPerYear": 10000, "excessKmPrice": 0.1, "fees": 100000}""";
        long leased = id(post("/api/car-costs/candidates", car(leasing, "")).andExpect(status().isCreated()));
        long copy = id(post("/api/car-costs/candidates/" + golf + "/duplicate", "")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.variant").value("GTI (Kopie)")));

        get("/api/car-costs/comparison?ids=%d,%d".formatted(leased, golf))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.kmPerYear").value(15000))
                .andExpect(jsonPath("$.cars[*].car.id").value(contains((int) leased, (int) golf)))
                .andExpect(jsonPath("$.cars[0].keyFigures").doesNotExist())
                .andExpect(jsonPath("$.cars[0].car.keyFigures.fullCostPerMonth").value(68678))
                .andExpect(jsonPath("$.cars[0].details.leasingCost").value(1626400))
                .andExpect(jsonPath("$.cars[0].details.oneOffs[*].kind")
                        .value(contains("special_payment", "fees", "excess_km")))
                .andExpect(jsonPath("$.cars[1].details.installment").isNumber())
                .andExpect(jsonPath("$.cars[1].details.breakdown[*].label")
                        .value(contains(
                                "Wertverlust", "Zinsen", "Versicherung", "Steuer", "Wartung & Reifen", "Energie")));

        get("/api/car-costs/comparison?ids=" + golf).andExpect(status().isOk());
        long fourth = id(post("/api/car-costs/candidates", car(STANDARD, "")).andExpect(status().isCreated()));
        long fifth = id(post("/api/car-costs/candidates", car(STANDARD, "")).andExpect(status().isCreated()));
        get("/api/car-costs/comparison?ids=%d,%d,%d,%d".formatted(golf, leased, copy, fourth))
                .andExpect(jsonPath("$.cars", hasSize(4)));
        get("/api/car-costs/comparison?ids=%d,%d,%d,%d,%d".formatted(golf, leased, copy, fourth, fifth))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("ids"));
        assertProblem(get("/api/car-costs/comparison?ids=999"), 404, "CAR_NOT_FOUND");
    }

    @Test
    void previewOfAnUnsavedCar() throws Exception {
        post("/api/car-costs/preview", car(STANDARD, ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyFigures.standardTerms")
                        .value("Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate"))
                .andExpect(jsonPath("$.details.computedInstallment").isNumber())
                .andExpect(jsonPath("$.details.oneOffs[*].kind").value(contains("down_payment", "balloon")));
        get("/api/car-costs/candidates").andExpect(jsonPath("$", hasSize(0)));
    }

    /** 500 cars, most with the standard financing (a 48-month schedule each), computed in under 300 ms. */
    @Test
    void fiveHundredCarsInUnder300Ms() throws Exception {
        dsl.execute("""
                INSERT INTO car_candidate (make, model, condition, price, drive, fuel_consumption, insurance_per_year,
                                           tax_per_year, maintenance_per_year, acquisition, down_payment, interest_rate,
                                           term_months, balloon)
                SELECT 'Marke ' || (i % 20), 'Modell ' || i, 'new', 2000000 + i * 1000, 'combustion', 5.5, 60000, 12000,
                       48000,
                       CASE WHEN i % 5 = 0 THEN 'financing' ELSE 'standard' END,
                       CASE WHEN i % 5 = 0 THEN 300000 END, CASE WHEN i % 5 = 0 THEN 4.9 END,
                       CASE WHEN i % 5 = 0 THEN 120 END, CASE WHEN i % 5 = 0 THEN 0 END
                FROM generate_series(1, 500) i""");
        get("/api/car-costs/candidates").andExpect(jsonPath("$", hasSize(500))); // warm-up

        long best = Long.MAX_VALUE;
        for (int run = 0; run < 3; run++) {
            long start = System.nanoTime();
            get("/api/car-costs/candidates").andExpect(status().isOk());
            best = Math.min(best, (System.nanoTime() - start) / 1_000_000);
        }
        assertThat(best).as("ms for 500 cars").isLessThan(300);
    }

    @Test
    void checkConstraintsPerKind() {
        String base = "INSERT INTO car_candidate (make, model, condition, price, drive, fuel_consumption,"
                + " electric_consumption, electric_share_percent, acquisition, %s) VALUES ('VW', 'Golf', 'new', 100,"
                + " '%s', %s, %s, %s, '%s', %s)";
        assertViolates(
                "car_candidate_standard_fields",
                base.formatted("down_payment", "combustion", "6.0", "NULL", "NULL", "standard", "100"));
        assertViolates(
                "car_candidate_cash_fields",
                base.formatted("monthly_rate", "combustion", "6.0", "NULL", "NULL", "cash", "100"));
        assertViolates(
                "car_candidate_financing_fields",
                base.formatted("down_payment", "combustion", "6.0", "NULL", "NULL", "financing", "100"));
        assertViolates(
                "car_candidate_leasing_fields",
                base.formatted("monthly_rate", "combustion", "6.0", "NULL", "NULL", "leasing", "100"));
        assertViolates(
                "car_candidate_combustion_fields",
                base.formatted("resale_value", "combustion", "NULL", "NULL", "NULL", "standard", "NULL"));
        assertViolates(
                "car_candidate_electric_fields",
                base.formatted("resale_value", "electric", "6.0", "17.0", "NULL", "standard", "NULL"));
        assertViolates(
                "car_candidate_plugin_fields",
                base.formatted("resale_value", "plugin_hybrid", "6.0", "17.0", "NULL", "standard", "NULL"));
        assertViolates("car_comparison_settings_single_row", "INSERT INTO car_comparison_settings (id) VALUES (2)");
        dsl.execute(base.formatted("resale_value", "plugin_hybrid", "6.0", "17.0", "40", "standard", "NULL"));
        assertThat(dsl.fetchCount(dsl.selectFrom("car_candidate"))).isEqualTo(1);
    }

    private void assertViolates(String constraint, String sql) {
        assertThatThrownBy(() -> dsl.execute(sql)).hasMessageContaining(constraint);
    }
}
