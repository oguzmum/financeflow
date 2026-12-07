package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The monthly overview of ADR-0009 §5, computed from orders only. */
class MonthlyOverviewTest {

    private static final long GIRO = 1;
    private static final long JAHRESKOSTEN = 2;
    private static final long NOTGROSCHEN = 3;
    private static final LocalDate TODAY = parse("2026-05-10");

    private static final StandingOrder SALARY =
            order(1, "Gehalt", StandingOrderKind.INCOME, GIRO, null, Interval.MONTHLY, "2026-01-28", null, 300_000);
    private static final StandingOrder RENT = order(
            2,
            "Miete",
            StandingOrderKind.EXPENSE,
            GIRO,
            null,
            Interval.MONTHLY,
            "2026-01-01",
            null,
            80_000,
            new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)));
    private static final StandingOrder GYM =
            order(3, "Fitness", StandingOrderKind.EXPENSE, GIRO, null, Interval.MONTHLY, "2026-01-15", null, 3_000);
    private static final StandingOrder TO_ANNUAL = order(
            4,
            "Jahreskosten",
            StandingOrderKind.TRANSFER,
            GIRO,
            JAHRESKOSTEN,
            Interval.MONTHLY,
            "2026-01-02",
            null,
            10_000);
    private static final StandingOrder TO_SAVINGS = order(
            5,
            "Notgroschen",
            StandingOrderKind.TRANSFER,
            GIRO,
            NOTGROSCHEN,
            Interval.MONTHLY,
            "2026-01-02",
            null,
            5_000);
    // paid from the annual-costs sub-account: not a cost of the main account
    private static final StandingOrder INSURANCE = order(
            6,
            "Haftpflicht",
            StandingOrderKind.EXPENSE,
            JAHRESKOSTEN,
            null,
            Interval.YEARLY,
            "2025-03-01",
            null,
            6_000);
    private static final StandingOrder CAR_TAX = order(
            7,
            "Kfz-Steuer",
            StandingOrderKind.EXPENSE,
            JAHRESKOSTEN,
            null,
            Interval.YEARLY,
            "2025-05-20",
            null,
            12_000);
    private static final StandingOrder ADAC = order(
            8, "ADAC", StandingOrderKind.EXPENSE, JAHRESKOSTEN, null, Interval.HALF_YEARLY, "2025-06-01", null, 5_005);
    // yearly cost paid from the main account: at its real date, not spread
    private static final StandingOrder BROADCAST =
            order(9, "Rundfunk", StandingOrderKind.EXPENSE, GIRO, null, Interval.YEARLY, "2025-08-15", null, 22_000);
    private static final StandingOrder ENDED = order(
            10, "Altvertrag", StandingOrderKind.EXPENSE, GIRO, null, Interval.MONTHLY, "2025-01-05", "2026-04-05", 999);

    private static final List<StandingOrder> ALL =
            List.of(SALARY, RENT, GYM, TO_ANNUAL, TO_SAVINGS, INSURANCE, CAR_TAX, ADAC, BROADCAST, ENDED);

    @Test
    void sectionsAndWhatIsLeft() {
        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, ALL, Map.of());

        assertThat(names(may.income())).containsExactly("Gehalt");
        assertThat(names(may.costs())).containsExactly("Miete", "Fitness"); // by due date; no yearly item in May
        assertThat(names(may.transfers())).containsExactly("Jahreskosten", "Notgroschen");
        assertThat(may.income().total()).isEqualTo(Money.ofCents(300_000));
        assertThat(may.costs().total()).isEqualTo(Money.ofCents(83_000));
        assertThat(may.transfers().total()).isEqualTo(Money.ofCents(15_000));
        assertThat(may.left()).isEqualTo(Money.ofCents(300_000 - 83_000 - 15_000));
    }

    @Test
    void yearlyItemAppearsOnlyInItsMonthWithTheAmountValidThen() {
        MonthlyOverview august = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 8), TODAY, ALL, Map.of());
        MonthlyOverview july = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 7), TODAY, ALL, Map.of());

        assertThat(names(august.costs())).containsExactly("Miete", "Fitness", "Rundfunk");
        assertThat(august.costs().total()).isEqualTo(Money.ofCents(90_000 + 3_000 + 22_000));
        assertThat(names(july.costs())).doesNotContain("Rundfunk");
    }

    @Test
    void skippedOccurrencesAreListedButCountInNoSum() {
        Map<Long, Map<LocalDate, StoredOccurrence>> stored = Map.of(
                RENT.id(),
                Map.of(
                        parse("2026-05-01"),
                        new StoredOccurrence(RENT.id(), parse("2026-05-01"), OccurrenceStatus.SKIPPED, null)),
                SALARY.id(),
                Map.of(
                        parse("2026-04-28"),
                        new StoredOccurrence(SALARY.id(), parse("2026-04-28"), OccurrenceStatus.BOOKED, 77L)));

        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, ALL, stored);
        MonthlyOverview april = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 4), TODAY, ALL, stored);

        MonthlyOverview.Item rent = may.costs().items().getFirst();
        assertThat(rent.occurrence().status()).isEqualTo(OccurrenceStatus.SKIPPED);
        assertThat(may.costs().total()).isEqualTo(Money.ofCents(3_000));
        assertThat(may.left()).isEqualTo(Money.ofCents(300_000 - 3_000 - 15_000));
        assertThat(april.income().items().getFirst().occurrence().status()).isEqualTo(OccurrenceStatus.BOOKED);
        assertThat(april.income().items().getFirst().occurrence().bookingId()).isEqualTo(77L);
        assertThat(names(april.costs())).contains("Altvertrag"); // ended on 05.04., still due in April
        assertThat(names(may.costs())).doesNotContain("Altvertrag");
    }

    @Test
    void recommendationForTheAnnualCostsAccountIsDisplayedOnlyAndNeverSummed() {
        MonthlyOverview may = withAnnualCosts(GIRO, ALL);

        assertThat(may.recommendations()).hasSize(1); // only the marked account, not Notgroschen
        MonthlyOverview.Recommendation r = may.recommendations().getFirst();
        assertThat(r.accountId()).isEqualTo(JAHRESKOSTEN);
        // every non-monthly expense order counts, wherever it is debited (Rundfunk from the main account, WP-55);
        // monthly ones (Miete, Fitness) and ended ones don't
        long yearly = 6_000 + 12_000 + 2 * 5_005 + 22_000;
        assertThat(r.yearlyTotal()).isEqualTo(Money.ofCents(yearly));
        assertThat(r.recommendedMonthly()).isEqualTo(Money.ofCents(Math.round(yearly / 12.0))); // 4167,5 → 4168
        assertThat(r.actualMonthly()).isEqualTo(Money.ofCents(10_000));
        assertThat(r.paidFrom())
                .extracting(p -> p.order().name())
                .containsExactly("ADAC", "Haftpflicht", "Kfz-Steuer", "Rundfunk");
        assertThat(r.paidFrom().getFirst().nextDueDate()).contains(parse("2026-06-01"));
        assertThat(r.paidFrom().get(2).nextDueDate()).contains(parse("2026-05-20"));
        assertThat(r.paidFrom().get(3).order().accountId()).isEqualTo(GIRO);

        MonthlyOverview.Item transfer = may.transfers().items().getFirst();
        assertThat(transfer.recommendedAmount()).contains(r.recommendedMonthly());
        assertThat(may.transfers().items().get(1).recommendedAmount()).isEmpty();
        assertThat(may.transfers().total()).isEqualTo(Money.ofCents(15_000)); // actual amounts only
    }

    @Test
    void noMarkedAccountMeansNoRecommendation() {
        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, ALL, Map.of());

        assertThat(may.recommendations()).isEmpty();
        assertThat(may.transfers().items())
                .allSatisfy(i -> assertThat(i.recommendedAmount()).isEmpty());
    }

    @Test
    void anUnmarkedTargetThatPaysAnExpenseGetsNoRecommendation() {
        long fun = 4;
        StandingOrder toFun =
                order(11, "Spaß", StandingOrderKind.TRANSFER, GIRO, fun, Interval.MONTHLY, "2026-01-02", null, 15_000);
        StandingOrder subscription =
                order(12, "Abo", StandingOrderKind.EXPENSE, fun, null, Interval.MONTHLY, "2026-01-10", null, 2_290);
        List<StandingOrder> orders = new java.util.ArrayList<>(ALL);
        orders.addAll(List.of(toFun, subscription));

        MonthlyOverview may = withAnnualCosts(GIRO, orders);

        assertThat(may.recommendations())
                .extracting(MonthlyOverview.Recommendation::accountId)
                .containsExactly(JAHRESKOSTEN);
        assertThat(may.transfers().items())
                .filteredOn(i -> i.order().id() == 11)
                .singleElement()
                .satisfies(i -> assertThat(i.recommendedAmount()).isEmpty());
    }

    @Test
    void noRecommendationWithoutATransferIntoTheMarkedAccount() {
        assertThat(withAnnualCosts(JAHRESKOSTEN, ALL).recommendations()).isEmpty();
    }

    @Test
    void annualCostsAccountHasItsOwnOverview() {
        MonthlyOverview may = MonthlyOverview.compute(JAHRESKOSTEN, YearMonth.of(2026, 5), TODAY, ALL, Map.of());

        assertThat(names(may.costs())).containsExactly("Kfz-Steuer");
        assertThat(may.income().items()).isEmpty(); // incoming transfers aren't income
        assertThat(may.left()).isEqualTo(Money.ofCents(-12_000));
        assertThat(may.recommendations()).isEmpty();
    }

    @Test
    void plannedChangesAndHints() {
        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, ALL, Map.of());

        assertThat(may.plannedChanges()).singleElement().satisfies(c -> {
            assertThat(c.order().name()).isEqualTo("Miete");
            assertThat(c.version().validFrom()).isEqualTo(parse("2026-07-01"));
            assertThat(c.previousAmount()).isEqualTo(Money.ofCents(80_000));
        });
        assertThat(may.costs().items().getFirst().nextAmountChange())
                .contains(new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)));
        assertThat(may.costs().items().get(1).nextAmountChange()).isEmpty();
    }

    @Test
    void ordersWithABookingErrorAreListed() {
        StandingOrder failing = new StandingOrder(
                GYM.id(),
                GYM.name(),
                GYM.kind(),
                GYM.accountId(),
                null,
                GYM.categoryId(),
                GYM.interval(),
                GYM.anchorDate(),
                null,
                GYM.bookFrom(),
                null,
                "Die Kategorie „Sport“ ist archiviert.",
                GYM.amounts());

        MonthlyOverview may =
                MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, List.of(SALARY, failing), Map.of());

        assertThat(may.errors()).extracting(StandingOrder::name).containsExactly("Fitness");
    }

    @Test
    void dueDatesBeforeBookFromAreShownAsNotBooked() {
        StandingOrder late = new StandingOrder(
                RENT.id(),
                RENT.name(),
                RENT.kind(),
                GIRO,
                null,
                RENT.categoryId(),
                RENT.interval(),
                RENT.anchorDate(),
                null,
                parse("2026-05-02"),
                null,
                null,
                RENT.amounts());

        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, List.of(late), Map.of());

        assertThat(may.costs().items().getFirst().occurrence().status()).isEqualTo(OccurrenceStatus.NOT_BOOKED);
        assertThat(may.costs().total()).isEqualTo(Money.ofCents(80_000)); // the plan still counts it
    }

    @Test
    void theStartOfAFutureOrderIsNoPlannedChange() {
        StandingOrder future =
                order(11, "Kita", StandingOrderKind.EXPENSE, GIRO, null, Interval.MONTHLY, "2026-08-01", null, 30_000);

        MonthlyOverview may = MonthlyOverview.compute(GIRO, YearMonth.of(2026, 5), TODAY, List.of(future), Map.of());

        assertThat(may.plannedChanges()).isEmpty();
    }

    private static List<String> names(MonthlyOverview.Section section) {
        return section.items().stream().map(i -> i.order().name()).toList();
    }

    private static StandingOrder order(
            long id,
            String name,
            StandingOrderKind kind,
            long accountId,
            Long toAccountId,
            Interval interval,
            String anchor,
            String end,
            long cents,
            AmountVersion... later) {
        List<AmountVersion> amounts = new java.util.ArrayList<>(List.of(later));
        amounts.add(new AmountVersion(parse(anchor), Money.ofCents(cents)));
        return new StandingOrder(
                id,
                name,
                kind,
                accountId,
                toAccountId,
                kind == StandingOrderKind.TRANSFER ? null : 100 + id,
                interval,
                parse(anchor),
                end == null ? null : parse(end),
                parse(anchor),
                null,
                null,
                amounts);
    }

    private static MonthlyOverview withAnnualCosts(long accountId, List<StandingOrder> orders) {
        return MonthlyOverview.compute(
                accountId, YearMonth.of(2026, 5), TODAY, orders, Map.of(), List.of(), JAHRESKOSTEN);
    }
}
