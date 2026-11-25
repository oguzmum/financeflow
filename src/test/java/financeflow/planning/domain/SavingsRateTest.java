package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The default savings rate from the standing orders into a depot (WP-46). */
class SavingsRateTest {

    private static final long GIRO = 1;
    private static final long DEPOT = 2;
    private static final long OTHER_DEPOT = 3; // closed or business: not in the depot set
    private static final LocalDate TODAY = parse("2026-05-10");

    private static StandingOrder transfer(
            long id, String name, long to, Interval interval, LocalDate endDate, AmountVersion... amounts) {
        return new StandingOrder(
                id,
                name,
                StandingOrderKind.TRANSFER,
                GIRO,
                to,
                null,
                interval,
                parse("2026-01-01"),
                endDate,
                parse("2026-01-01"),
                null,
                null,
                List.of(amounts));
    }

    private static AmountVersion amount(String validFrom, long cents) {
        return new AmountVersion(parse(validFrom), Money.ofCents(cents));
    }

    @Test
    void sumsMonthlyTransfersIntoDepotsWithTheAmountValidToday() {
        List<StandingOrder> orders = List.of(
                transfer(
                        1,
                        "Sparplan Welt",
                        DEPOT,
                        Interval.MONTHLY,
                        null,
                        amount("2026-01-01", 30_000),
                        amount("2026-04-01", 40_000),
                        amount("2026-07-01", 50_000)),
                transfer(2, "Extra", DEPOT, Interval.MONTHLY, null, amount("2026-01-01", 10_000)),
                transfer(3, "Ende", DEPOT, Interval.MONTHLY, parse("2026-05-09"), amount("2026-01-01", 99_900)),
                transfer(4, "Anderes Depot", OTHER_DEPOT, Interval.MONTHLY, null, amount("2026-01-01", 77_700)),
                transfer(5, "Tagesgeld", 9, Interval.MONTHLY, null, amount("2026-01-01", 55_500)),
                transfer(6, "Bonus", DEPOT, Interval.YEARLY, null, amount("2026-01-01", 100_000)),
                transfer(7, "Quartal", DEPOT, Interval.QUARTERLY, null, amount("2026-01-01", 100_000)));

        SavingsRate rate = SavingsRate.from(orders, Set.of(DEPOT), TODAY);

        assertThat(rate.amount()).contains(Money.ofCents(50_000));
        assertThat(rate.sources()).extracting(s -> s.order().name()).containsExactly("Extra", "Sparplan Welt");
        assertThat(rate.sources())
                .extracting(SavingsRate.Source::amount)
                .containsExactly(Money.ofCents(10_000), Money.ofCents(40_000));
        assertThat(rate.ignoredNonMonthly()).isEqualTo(2);
    }

    @Test
    void noOrderMeansNoDefault() {
        SavingsRate rate = SavingsRate.from(
                List.of(transfer(6, "Bonus", DEPOT, Interval.YEARLY, null, amount("2026-01-01", 100_000))),
                Set.of(DEPOT),
                TODAY);
        assertThat(rate.amount()).isEqualTo(Optional.empty());
        assertThat(rate.ignoredNonMonthly()).isEqualTo(1);
        assertThat(SavingsRate.from(List.of(), Set.of(DEPOT), TODAY).amount()).isEmpty();
    }
}
