package financeflow.portfolio.web;

import static java.time.LocalDate.parse;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.planning.TestClock;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

/** {@code /portfolio} (WP-49): positions, valuations and the market value, against the contract. Fictional data. */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class PortfolioApiIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    private long giro;
    private long depot;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-25"));
        giro = account("Girokonto", "checking", "private");
        depot = account("Depot", "brokerage", "private");
        transfer("2026-08-01", 500_000, giro, depot);
        transfer("2026-09-01", 50_000, giro, depot);
        transfer("2026-10-01", 50_000, giro, depot);
    }

    private long etf(String name, String isin) throws Exception {
        String saved = body(put("/api/savings-plan", """
                {"etfs": [{"name": "%s", "isin": "%s", "status": "held", "targetPermille": 1000}]}""".formatted(name, isin)).andExpect(status().isOk()));
        return ((Number) JsonPath.read(saved, "$.etfs[0].id")).longValue();
    }

    /** Welt-ETF (linked to the savings plan) and Apple; returns their ids. */
    private long[] positions() throws Exception {
        long welt = etf("Welt-ETF", "IE00B4L5Y983");
        String saved = body(put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"savingsPlanEtfId": %d}, {"name": "Apple", "isin": "US0378331005"}]}""".formatted(welt))
                .andExpect(status().isOk()));
        return new long[] {
            ((Number) JsonPath.read(saved, "$.positions[0].id")).longValue(),
            ((Number) JsonPath.read(saved, "$.positions[1].id")).longValue()
        };
    }

    private long valuation(String date, long cash, long[] ids, long... values) throws Exception {
        String lines = IntStream.range(0, values.length)
                .mapToObj(i -> "{\"positionId\": %d, \"value\": %d}".formatted(ids[i], values[i]))
                .collect(Collectors.joining(","));
        return id(post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "%s", "cash": %d, "lines": [%s]}""".formatted(date, cash, lines))
                .andExpect(status().isCreated()));
    }

    @Test
    void withoutValuationTheMarketValueIsTheBookedBalance() throws Exception {
        account("Firmendepot", "brokerage", "business");
        get("/api/portfolio?scope=private")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("private"))
                .andExpect(jsonPath("$.depots", hasSize(1)))
                .andExpect(jsonPath("$.depots[0].account.name").value("Depot"))
                .andExpect(jsonPath("$.depots[0].bookedBalance").value(600_000))
                .andExpect(jsonPath("$.depots[0].marketValue").value(600_000))
                .andExpect(jsonPath("$.depots[0].basis").value("booked"))
                .andExpect(jsonPath("$.depots[0].asOf").doesNotExist())
                .andExpect(jsonPath("$.depots[0].carriedForward").value(false))
                .andExpect(jsonPath("$.depots[0].gain").value(0))
                .andExpect(jsonPath("$.depots[0].gainPermille").value(0))
                .andExpect(jsonPath("$.depots[0].valuationCount").value(0))
                .andExpect(jsonPath("$.depots[0].latest").doesNotExist());
        get("/api/portfolio?scope=business")
                .andExpect(jsonPath("$.depots[0].account.name").value("Firmendepot"));
    }

    @Test
    void enterValuationsAndReadTheFigures() throws Exception {
        long[] ids = positions();
        get("/api/portfolio/accounts/" + depot + "/positions")
                .andExpect(jsonPath("$.positions[0].name").value("Welt-ETF"))
                .andExpect(jsonPath("$.positions[0].isin").value("IE00B4L5Y983"))
                .andExpect(jsonPath("$.positions[0].savingsPlanEtfId").isNumber())
                .andExpect(jsonPath("$.positions[1].savingsPlanEtfId").doesNotExist());

        get("/api/portfolio/accounts/" + depot + "/valuations/draft?date=2026-09-30")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-09-30"))
                .andExpect(jsonPath("$.bookedBalance").value(550_000))
                .andExpect(jsonPath("$.cash").value(0))
                .andExpect(jsonPath("$.previousDate").doesNotExist())
                .andExpect(jsonPath("$.lines[*].name").value(contains("Welt-ETF", "Apple")))
                .andExpect(jsonPath("$.lines[*].value").value(contains(0, 0)))
                .andExpect(jsonPath("$.lines[*].inPrevious").value(contains(false, false)));

        long first = id(post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "2026-09-30", "cash": 1000, "note": "Monatsende",
                 "lines": [{"positionId": %d, "value": 400000, "units": 40.5},
                           {"positionId": %d, "value": 170000, "units": 10}]}""".formatted(ids[0], ids[1]))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.marketValue").value(571_000))
                .andExpect(jsonPath("$.bookedBalance").value(550_000))
                .andExpect(jsonPath("$.gain").value(21_000))
                .andExpect(jsonPath("$.gainPermille").value(38))
                .andExpect(jsonPath("$.previousDate").doesNotExist())
                .andExpect(jsonPath("$.lines[*].sharePermille").value(contains(702, 298)))
                .andExpect(jsonPath("$.lines[0].units").value(40.5))
                .andExpect(jsonPath("$.lines[0].pricePerUnit").value(98.7654))
                .andExpect(jsonPath("$.lines[0].change").doesNotExist())
                .andExpect(jsonPath("$.lines[0].status").value("held")));

        // carried forward: +500 € booked on 01.10. after the valuation
        get("/api/portfolio?scope=private")
                .andExpect(jsonPath("$.depots[0].marketValue").value(621_000))
                .andExpect(jsonPath("$.depots[0].bookedBalance").value(600_000))
                .andExpect(jsonPath("$.depots[0].basis").value("valuation"))
                .andExpect(jsonPath("$.depots[0].asOf").value("2026-09-30"))
                .andExpect(jsonPath("$.depots[0].carriedForward").value(true))
                .andExpect(jsonPath("$.depots[0].flowsSinceValuation").value(50_000))
                .andExpect(jsonPath("$.depots[0].gain").value(21_000))
                .andExpect(jsonPath("$.depots[0].latest.id").value(first));

        // the draft of the next one starts with the previous values; a new position inline
        get("/api/portfolio/accounts/" + depot + "/valuations/draft?date=2026-10-31")
                .andExpect(jsonPath("$.previousDate").value("2026-09-30"))
                .andExpect(jsonPath("$.previousMarketValue").value(571_000))
                .andExpect(jsonPath("$.cash").value(1000))
                .andExpect(jsonPath("$.lines[*].value").value(contains(400_000, 170_000)))
                .andExpect(jsonPath("$.lines[0].units").value(40.5))
                .andExpect(jsonPath("$.lines[*].inPrevious").value(contains(true, true)));
        // a date that already has a valuation: the draft carries that valuation's own values
        get("/api/portfolio/accounts/" + depot + "/valuations/draft?date=2026-09-30")
                .andExpect(jsonPath("$.existingValuationId").value(first))
                .andExpect(jsonPath("$.previousDate").doesNotExist())
                .andExpect(jsonPath("$.cash").value(1000))
                .andExpect(jsonPath("$.lines[*].value").value(contains(400_000, 170_000)))
                .andExpect(jsonPath("$.lines[*].inPrevious").value(contains(true, true)));

        long second = id(post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "2026-10-31", "lines": [{"positionId": %d, "value": 440000},
                                                  {"name": "Anleihe", "value": 10000}]}""".formatted(ids[0]))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.previousDate").value("2026-09-30"))
                .andExpect(jsonPath("$.lines[*].name").value(contains("Welt-ETF", "Apple", "Anleihe")))
                .andExpect(jsonPath("$.lines[*].status").value(contains("held", "removed", "new")))
                .andExpect(jsonPath("$.lines[*].change").value(contains(40_000, -170_000, 10_000)))
                .andExpect(jsonPath("$.lines[0].changePermille").value(100))
                .andExpect(jsonPath("$.lines[2].changePermille").doesNotExist())
                .andExpect(jsonPath("$.lines[*].sharePermille").value(contains(978, 0, 22))));
        get("/api/portfolio/accounts/" + depot + "/positions")
                .andExpect(jsonPath("$.positions[*].name").value(contains("Welt-ETF", "Apple", "Anleihe")));

        get("/api/portfolio/accounts/" + depot + "/valuations")
                .andExpect(jsonPath("$[*].id").value(contains((int) second, (int) first)))
                .andExpect(jsonPath("$[0].marketValue").value(450_000))
                .andExpect(jsonPath("$[0].bookedBalance").value(600_000))
                .andExpect(jsonPath("$[0].gain").value(-150_000))
                .andExpect(jsonPath("$[1].note").value("Monatsende"));

        put("/api/portfolio/valuations/" + second, """
                {"date": "2026-10-30", "cash": -500, "lines": [{"positionId": %d, "value": 640000}]}""".formatted(ids[0]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-10-30"))
                .andExpect(jsonPath("$.marketValue").value(639_500));
        get("/api/portfolio/valuations/" + second).andExpect(jsonPath("$.cash").value(-500));

        delete("/api/portfolio/valuations/" + second).andExpect(status().isNoContent());
        assertProblem(get("/api/portfolio/valuations/" + second), 404, "NOT_FOUND");
        get("/api/portfolio?scope=private")
                .andExpect(jsonPath("$.depots[0].valuationCount").value(1));
    }

    @Test
    void validation() throws Exception {
        long[] ids = positions();
        String one = """
                {"date": "%s", "lines": [{"positionId": %d, "value": 100}]}""";

        assertProblem(
                        post("/api/portfolio/accounts/" + giro + "/valuations", one.formatted("2026-10-31", ids[0])),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("account"));
        assertProblem(get("/api/portfolio/accounts/" + giro + "/positions"), 400, "VALIDATION");
        assertProblem(get("/api/portfolio/accounts/999/valuations"), 404, "NOT_FOUND");
        assertProblem(
                        post("/api/portfolio/accounts/" + depot + "/valuations", one.formatted("2026-11-26", ids[0])),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("date"))
                .andExpect(jsonPath("$.errors[0].message").value("Ein Stichtag kann nicht in der Zukunft liegen."));

        post("/api/portfolio/accounts/" + depot + "/valuations", one.formatted("2026-10-31", ids[0]))
                .andExpect(status().isCreated());
        assertProblem(
                        post("/api/portfolio/accounts/" + depot + "/valuations", one.formatted("2026-10-31", ids[1])),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].message").value("Für den 31.10.2026 gibt es schon einen Stichtag."));
        assertProblem(
                        post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "2026-11-01", "lines": [{"positionId": %d, "value": -1}]}""".formatted(ids[0])),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].value"));

        // Welt-ETF has a line: archive yes, delete no; Apple (archived) wasn't in the previous valuation
        assertProblem(put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"id": %d, "name": "Apple"}]}""".formatted(ids[1])), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("positions"));
        put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"id": %d, "name": "Welt-ETF", "archived": true}, {"id": %d, "name": "Apple", "archived": true}]}""".formatted(ids[0], ids[1]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions[*].archived").value(contains(true, true)));
        post("/api/portfolio/accounts/" + depot + "/valuations", one.formatted("2026-11-10", ids[0]))
                .andExpect(status().isCreated());
        assertProblem(
                        post("/api/portfolio/accounts/" + depot + "/valuations", one.formatted("2026-11-20", ids[1])),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("lines[0].positionId"));

        // Apple has no lines: it can be deleted; 51 positions are too many
        put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"id": %d, "name": "Welt-ETF", "archived": true}]}""".formatted(ids[0]))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positions", hasSize(1)));
        String many = IntStream.range(0, 51)
                .mapToObj(i -> "{\"name\": \"Aktie " + i + "\"}")
                .collect(Collectors.joining(","));
        assertProblem(
                        put("/api/portfolio/accounts/" + depot + "/positions", "{\"positions\": [" + many + "]}"),
                        400,
                        "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("positions"));
        assertProblem(put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"id": %d, "name": "Welt-ETF", "archived": true}, {"name": "X", "isin": "IE00B4L5Y984"}]}""".formatted(ids[0])), 400, "VALIDATION")
                .andExpect(jsonPath("$.errors[0].field").value("positions[1].isin"));
    }

    @Test
    void deletingTheSavingsPlanEtfClearsTheLink() throws Exception {
        long[] ids = positions();
        valuation("2026-10-31", 0, ids, 300_000, 100_000);
        get("/api/savings-plan")
                .andExpect(jsonPath("$.etfs[0].linkedPositions").value(1))
                .andExpect(jsonPath("$.etfs[0].actualPermille").value(1000))
                .andExpect(jsonPath("$.actualAsOf").value("2026-10-31"));

        put("/api/savings-plan", """
                {"etfs": [{"name": "Schwellenländer-ETF", "status": "planned", "targetPermille": 1000}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.etfs[0].linkedPositions").value(0))
                .andExpect(jsonPath("$.etfs[0].actualPermille").doesNotExist());
        get("/api/portfolio/accounts/" + depot + "/positions")
                .andExpect(jsonPath("$.positions[0].name").value("Welt-ETF"))
                .andExpect(jsonPath("$.positions[0].savingsPlanEtfId").doesNotExist());
    }

    @Test
    void closedDepotWithValuationsStaysAndASoldOutDepotEndsAtZero() throws Exception {
        long[] ids = positions();
        valuation("2026-10-31", 0, ids, 500_000, 150_000); // 650.000 worth, 600.000 paid in
        transfer("2026-11-10", 650_000, depot, giro); // sold, proceeds with the gain moved out
        get("/api/portfolio?scope=private")
                .andExpect(jsonPath("$.depots[0].marketValue").value(0))
                .andExpect(jsonPath("$.depots[0].bookedBalance").value(-50_000))
                .andExpect(jsonPath("$.depots[0].gainPermille").doesNotExist());

        post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "2026-11-10", "lines": [{"positionId": %d, "value": 0}, {"positionId": %d, "value": 0}]}""".formatted(ids[0], ids[1]))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lines[*].sharePermille").value(contains(0, 0)));
        get("/api/portfolio?scope=private")
                .andExpect(jsonPath("$.depots[0].marketValue").value(0))
                .andExpect(jsonPath("$.depots[0].carriedForward").value(true));
    }
}
