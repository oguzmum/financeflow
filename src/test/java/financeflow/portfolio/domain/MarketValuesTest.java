package financeflow.portfolio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** The market value at a date (ADR-0011 §2): valuation + booked flows since, booked balance before the first one. */
class MarketValuesTest {

    private static final long DEPOT = 7;

    private static LocalDate d(String iso) {
        return LocalDate.parse(iso);
    }

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    /** Booked balance after each day with bookings. */
    private static NavigableMap<LocalDate, Money> booked(Object... dateAndEuros) {
        NavigableMap<LocalDate, Money> timeline = new TreeMap<>();
        for (int i = 0; i < dateAndEuros.length; i += 2) {
            timeline.put(d((String) dateAndEuros[i]), eur(((Number) dateAndEuros[i + 1]).longValue()));
        }
        return timeline;
    }

    private static MarketValue at(
            String date, NavigableMap<LocalDate, Money> valuations, NavigableMap<LocalDate, Money> booked) {
        return MarketValues.at(DEPOT, d(date), valuations, booked);
    }

    // deposits of 500 € on the 1st of each month from August
    private final NavigableMap<LocalDate, Money> booked =
            booked("2026-08-01", 500, "2026-09-01", 1000, "2026-10-01", 1500, "2026-10-31", 1600, "2026-11-01", 2100);

    @Test
    void beforeTheFirstValuationTheMarketValueIsTheBookedBalance() {
        NavigableMap<LocalDate, Money> valuations = new TreeMap<>(Map.of(d("2026-10-31"), eur(1800)));

        MarketValue value = at("2026-09-30", valuations, booked);

        assertThat(value.value()).isEqualTo(eur(1000));
        assertThat(value.booked()).isEqualTo(eur(1000));
        assertThat(value.fromValuation()).isFalse();
        assertThat(value.carriedForward()).isFalse();
        assertThat(value.asOf()).isNull();
        assertThat(value.gain()).isEqualTo(Money.ZERO);
        assertThat(value.flowsSinceValuation()).isEqualTo(Money.ZERO);
        assertThat(at("2026-07-31", valuations, booked).value()).isEqualTo(Money.ZERO);
    }

    @Test
    void onTheValuationDateBookingsOfThatDayAreIncluded() {
        // the 100 € booked on 31.10. are already in the valuation of 31.10.
        NavigableMap<LocalDate, Money> valuations = new TreeMap<>(Map.of(d("2026-10-31"), eur(1800)));

        MarketValue value = at("2026-10-31", valuations, booked);

        assertThat(value.value()).isEqualTo(eur(1800));
        assertThat(value.booked()).isEqualTo(eur(1600));
        assertThat(value.asOf()).isEqualTo(d("2026-10-31"));
        assertThat(value.carriedForward()).isFalse();
        assertThat(value.gain()).isEqualTo(eur(200));
        assertThat(value.gainPermille()).isEqualTo(125);
    }

    @Test
    void carriedForwardWithDepositsAndWithdrawalsAfterTheDate() {
        NavigableMap<LocalDate, Money> valuations = new TreeMap<>(Map.of(d("2026-10-31"), eur(1800)));
        NavigableMap<LocalDate, Money> withWithdrawal = new TreeMap<>(booked);
        withWithdrawal.put(d("2026-11-10"), eur(1900)); // 200 € out

        MarketValue value = at("2026-11-30", valuations, withWithdrawal);

        assertThat(value.value()).isEqualTo(eur(1800 + 500 - 200));
        assertThat(value.booked()).isEqualTo(eur(1900));
        assertThat(value.carriedForward()).isTrue();
        assertThat(value.flowsSinceValuation()).isEqualTo(eur(300));
        assertThat(value.gain()).isEqualTo(eur(200));
    }

    @Test
    void twoValuationsInOneMonthTheLaterOneCounts() {
        NavigableMap<LocalDate, Money> valuations =
                new TreeMap<>(Map.of(d("2026-10-05"), eur(1450), d("2026-10-20"), eur(1700)));

        assertThat(at("2026-10-10", valuations, booked).value()).isEqualTo(eur(1450));
        assertThat(at("2026-10-31", valuations, booked).value()).isEqualTo(eur(1700 + 100));
        assertThat(at("2026-10-31", valuations, booked).asOf()).isEqualTo(d("2026-10-20"));
    }

    @Test
    void saleAndTransferOutGoesToAboutZeroAndAFinalZeroValuationMakesItExact() {
        // 2.100 € paid in, worth 2.600 € on 10.11.; sold and 2.590 € (with the gain, after a fee) moved out on 20.11.
        NavigableMap<LocalDate, Money> timeline = new TreeMap<>(booked);
        timeline.put(d("2026-11-20"), eur(2100 - 2590));
        NavigableMap<LocalDate, Money> valuations = new TreeMap<>(Map.of(d("2026-11-10"), eur(2600)));

        MarketValue afterSale = at("2026-11-30", valuations, timeline);
        assertThat(afterSale.value()).isEqualTo(eur(10)); // about 0: the fee isn't booked
        assertThat(afterSale.booked()).isEqualTo(eur(-490));

        valuations.put(d("2026-11-25"), Money.ZERO);
        MarketValue closed = at("2026-11-30", valuations, timeline);
        assertThat(closed.value()).isEqualTo(Money.ZERO);
        assertThat(closed.gain()).isEqualTo(eur(490));
        assertThat(closed.gainPermille()).isNull(); // booked ≤ 0: no percentage
    }

    @Test
    void gainPercentRoundsHalfUpAndNeedsAPositiveBookedBalance() {
        assertThat(MarketValue.permille(Money.ofCents(1), Money.ofCents(2000))).isEqualTo(1); // 0,05 % → 0,1 %
        assertThat(MarketValue.permille(Money.ofCents(-1), Money.ofCents(2000))).isEqualTo(-1);
        assertThat(MarketValue.permille(eur(100), Money.ZERO)).isNull();
        assertThat(MarketValue.permille(eur(100), eur(-5))).isNull();
    }

    @Test
    void batchForManyDepotsAndDates() {
        NavigableMap<LocalDate, Money> valuations = new TreeMap<>(Map.of(d("2026-10-31"), eur(1800)));
        MarketValues values = MarketValues.compute(
                List.of(DEPOT, 8L),
                List.of(d("2026-09-30"), d("2026-11-30")),
                Map.of(DEPOT, valuations),
                Map.of(DEPOT, booked, 8L, booked("2026-01-01", 50)));

        assertThat(values.at(DEPOT, d("2026-11-30")).value()).isEqualTo(eur(2300));
        assertThat(values.at(8, d("2026-11-30")).value()).isEqualTo(eur(50));
        assertThat(values.hasValuations(DEPOT)).isTrue();
        assertThat(values.hasValuations(8)).isFalse();
        assertThat(values.sum(List.of(DEPOT, 8L), d("2026-09-30"))).isEqualTo(eur(1050));
        assertThatThrownBy(() -> values.at(DEPOT, d("2026-10-01"))).isInstanceOf(IllegalArgumentException.class);
    }
}
