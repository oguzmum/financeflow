package financeflow.portfolio.web;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.ledger.LedgerQueries;
import financeflow.planning.TestClock;
import financeflow.portfolio.PortfolioService;
import financeflow.portfolio.domain.MarketValues;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Where the market value is used (WP-49): balance history and total wealth (WP-43), the projection's start (WP-41),
 * the savings plan's start capital and actual shares (WP-46), and the batch API with one ledger query per request.
 * "Today" is 25.11.2026; the depot got 5.000 € in August and 500 € on 01.09. and 01.10.; valued 5.710 € on 30.09.
 */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class MarketValueUsesIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @MockitoSpyBean
    private LedgerQueries ledger;

    @Autowired
    private PortfolioService portfolio;

    private long giro;
    private long depot;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-11-25"));
        giro = account("Girokonto", "checking", "private");
        depot = account("Depot", "brokerage", "private");
        long gehalt = incomeCategory("Gehalt");
        income("2026-08-01", 800_000, giro, gehalt);
        transfer("2026-08-01", 500_000, giro, depot);
        transfer("2026-09-01", 50_000, giro, depot);
        transfer("2026-10-01", 50_000, giro, depot);
    }

    private void valuate() throws Exception {
        String saved = body(put("/api/savings-plan", """
                {"etfs": [{"name": "Welt-ETF", "status": "held", "targetPermille": 700},
                          {"name": "Schwellenländer-ETF", "status": "held", "targetPermille": 300}]}""").andExpect(status().isOk()));
        long welt = ((Number) JsonPath.read(saved, "$.etfs[0].id")).longValue();
        long em = ((Number) JsonPath.read(saved, "$.etfs[1].id")).longValue();
        String positions = body(put("/api/portfolio/accounts/" + depot + "/positions", """
                {"positions": [{"savingsPlanEtfId": %d}, {"savingsPlanEtfId": %d}, {"name": "Apple"}]}""".formatted(welt, em))
                .andExpect(status().isOk()));
        List<Integer> ids = JsonPath.read(positions, "$.positions[*].id");
        post("/api/portfolio/accounts/" + depot + "/valuations", """
                {"date": "2026-09-30", "cash": 1000, "lines": [
                  {"positionId": %d, "value": 300000}, {"positionId": %d, "value": 100000},
                  {"positionId": %d, "value": 170000}]}""".formatted(ids.get(0), ids.get(1), ids.get(2)))
                .andExpect(status().isCreated());
    }

    @Test
    void withoutValuationEverythingStaysAsItIs() throws Exception {
        get("/api/balance-history?account=%d&range=12m".formatted(depot))
                .andExpect(jsonPath("$.withoutMarketValue").value(true))
                .andExpect(jsonPath("$.hasMarketValue").value(false))
                .andExpect(jsonPath("$.openingMarketValue").doesNotExist())
                .andExpect(jsonPath("$.months[0].marketValue").doesNotExist());
        get("/api/projection?account=%d&months=6".formatted(depot))
                .andExpect(jsonPath("$.startBalance").value(600_000))
                .andExpect(jsonPath("$.startMarketValueAsOf").doesNotExist());
        get("/api/savings-plan")
                .andExpect(jsonPath("$.startCapitalDefault").value(600_000))
                .andExpect(jsonPath("$.startCapitalAsOf").doesNotExist());
    }

    @Test
    void balanceHistoryOfTheDepotUsesTheMarketValue() throws Exception {
        valuate();
        get("/api/balance-history?account=%d&range=12m".formatted(depot))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.withoutMarketValue").value(false))
                .andExpect(jsonPath("$.hasMarketValue").value(true))
                .andExpect(jsonPath("$.openingBalance").value(0))
                .andExpect(jsonPath("$.openingMarketValue").value(0))
                .andExpect(jsonPath("$.months[*].month").value(contains(8, 9, 10, 11)))
                .andExpect(jsonPath("$.months[*].endBalance").value(contains(500_000, 550_000, 600_000, 600_000)))
                .andExpect(jsonPath("$.months[*].marketValue").value(contains(500_000, 571_000, 621_000, 621_000)))
                .andExpect(jsonPath("$.months[0].valuationDate").doesNotExist())
                .andExpect(jsonPath("$.months[1].valuationDate").value("2026-09-30"))
                .andExpect(jsonPath("$.months[2].valuationDate").value("2026-09-30"))
                .andExpect(jsonPath("$.months[*].carriedForward").value(contains(false, false, true, true)));
    }

    @Test
    void totalWealthAndDepotsWithMarketValueBookedInvariantUnchanged() throws Exception {
        valuate();
        get("/api/balance-history?group=total&scope=private&range=12m")
                .andExpect(jsonPath("$.hasMarketValue").value(true))
                .andExpect(jsonPath("$.months[*].endBalance").value(contains(800_000, 800_000, 800_000, 800_000)))
                .andExpect(jsonPath("$.months[*].marketValue").value(contains(800_000, 821_000, 821_000, 821_000)))
                .andExpect(jsonPath("$.months[*].brokerage").value(contains(500_000, 550_000, 600_000, 600_000)))
                .andExpect(jsonPath("$.months[*].brokerageMarketValue")
                        .value(contains(500_000, 571_000, 621_000, 621_000)))
                .andExpect(jsonPath("$.months[*].liquid").value(contains(300_000, 250_000, 200_000, 200_000)))
                .andExpect(jsonPath("$.openingBrokerageMarketValue").value(0));
        get("/api/balance-history?group=brokerage&scope=private&range=12m")
                .andExpect(jsonPath("$.months[*].marketValue").value(contains(500_000, 571_000, 621_000, 621_000)));

        // WP-43 invariant: the last month end is the booked balance of the ledger today
        String body = body(get("/api/balance-history?group=total&scope=private&range=all"));
        List<Integer> ends = JsonPath.read(body, "$.months[*].endBalance");
        Map<Long, Money> booked = ledger.balances(parse("2026-11-25"));
        assertThat((long) ends.getLast())
                .isEqualTo(booked.values().stream().mapToLong(Money::cents).sum());
    }

    @Test
    void projectionStartsFromTheMarketValue() throws Exception {
        valuate();
        get("/api/projection?account=%d&months=6".formatted(depot))
                .andExpect(jsonPath("$.startBalance").value(621_000))
                .andExpect(jsonPath("$.startMarketValueAsOf").value("2026-09-30"))
                .andExpect(jsonPath("$.endBalance").value(621_000));
        get("/api/projection?group=total&scope=private&months=6&variable=false")
                .andExpect(jsonPath("$.startBalance").value(821_000))
                .andExpect(jsonPath("$.startMarketValueAsOf").value("2026-09-30"))
                .andExpect(jsonPath("$.months[0].brokerage").value(621_000))
                .andExpect(jsonPath("$.months[0].liquid").value(200_000));
    }

    @Test
    void savingsPlanStartCapitalAndActualShares() throws Exception {
        valuate();
        get("/api/savings-plan")
                .andExpect(jsonPath("$.startCapitalDefault").value(621_000))
                .andExpect(jsonPath("$.startCapitalAsOf").value("2026-09-30"))
                .andExpect(jsonPath("$.actualAsOf").value("2026-09-30"))
                // linked positions only: 300.000 and 100.000, Apple and the cash don't count
                .andExpect(jsonPath("$.etfs[*].actualPermille").value(contains(750, 250)))
                .andExpect(jsonPath("$.etfs[*].linkedPositions").value(contains(1, 1)));
    }

    @Test
    void batchForFiveDepotsAndSixtyMonthEndsUsesOneLedgerQuery() throws Exception {
        List<Long> depots = new ArrayList<>(List.of(depot));
        for (int i = 1; i < 5; i++) {
            long other = account("Depot " + i, "brokerage", "private");
            transfer("2022-01-0" + i, 10_000L * i, giro, other);
            post("/api/portfolio/accounts/" + other + "/valuations", """
                    {"date": "2024-06-30", "cash": %d, "lines": []}""".formatted(20_000 * i))
                    .andExpect(status().isCreated());
            depots.add(other);
        }
        List<LocalDate> monthEnds = new ArrayList<>();
        for (int m = 0; m < 60; m++) {
            monthEnds.add(YearMonth.of(2021, 12).plusMonths(m).atEndOfMonth());
        }

        clearInvocations(ledger);
        MarketValues values = portfolio.marketValues(depots, monthEnds);
        verify(ledger, times(1)).balanceTimelines(any(), any());
        verify(ledger, never()).balances(any());

        assertThat(values.at(depots.get(2), parse("2024-05-31")).value()).isEqualTo(Money.ofCents(20_000));
        assertThat(values.at(depots.get(2), parse("2024-06-30")).value()).isEqualTo(Money.ofCents(40_000));
        assertThat(values.at(depot, parse("2026-10-31")).value()).isEqualTo(Money.ofCents(600_000));

        // the balance history of the Depots over 5 years: one ledger query for all its market values
        clearInvocations(ledger);
        get("/api/balance-history?group=brokerage&scope=private&range=5y").andExpect(status().isOk());
        verify(ledger, times(1)).balanceTimelines(any(), any());
    }
}
