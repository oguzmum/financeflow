package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import financeflow.ledger.domain.AccountKind;
import financeflow.planning.domain.RepaymentPlan.Choice;
import financeflow.planning.domain.RepaymentPlan.Scenario;
import financeflow.planning.domain.RepaymentScenarios.Account;
import financeflow.planning.domain.RepaymentScenarios.OneOff;
import financeflow.planning.domain.RepaymentScenarios.Overdraft;
import financeflow.planning.domain.RepaymentScenarios.Purpose;
import financeflow.planning.domain.RepaymentScenarios.Result;
import financeflow.planning.domain.RepaymentScenarios.Situation;
import financeflow.planning.domain.RepaymentScenarios.Target;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;

/** The scenarios of ADR-0015 with fictional figures; pure domain code, no database. */
class RepaymentScenariosTest {

    private static final long GIRO = 1;
    private static final long RESERVE = 2;
    private static final long SAVINGS = 3;
    private static final long DEPOT = 4;
    private static final long BROKER = 5;
    private static final long YEARLY_COSTS = 6;
    private static final long SPENDING = 7;

    private static final Target FIRST = new Target(Purpose.FIRST, YEARLY_COSTS, null);
    private static final Target TO_RESERVE = new Target(Purpose.RESERVE, RESERVE, null);
    private static final Target FOR_CAR = new Target(Purpose.FINANCING, SAVINGS, 1L);
    private static final Target FOR_LOAN = new Target(Purpose.ONE_OFF, SAVINGS, 9L);
    private static final Target TO_DEPOT = Target.other(DEPOT);

    private static final LocalDate TODAY = parse("2026-12-31");
    private static final Choice NOTHING = choice(0, null, 0, null);

    /** 6.000 € without interest, 100 € per month, 4.900 € balloon payment after a year. */
    private static final Financing CAR = financing("0", 600_000, 10_000, "2027-01-15", "2027-12-15");

    @Test
    void handComputedYearWithoutReturns() {
        // Giro 1.000 €, 1.000 € income, 300 € living costs, 500 € aside: +100 € per month after the 100 € installment
        RepaymentScenarios result = compute(CAR, settings(0, 0, 0, 0), NOTHING);

        // both need a new loan over 12 months, so both are compared a year later
        assertThat(result.horizon()).isEqualTo(parse("2028-12-31"));
        assertThat(result.results()).extracting(Result::scenario).containsExactly(Scenario.FINANCE, Scenario.SAVE);
        // Assets 1.000 + 10.000, 24 × 700 € surplus, all 6.000 € of debt paid: only the new loan's interest differs
        assertThat(result.results())
                .allSatisfy(r -> assertThat(
                                r.wealth().plus(r.newLoan().interest()).cents())
                        .isCloseTo(eur(1_000 + 10_000 + 24 * 700 - 6_000).cents(), within(10L)));
        assertThat(result.best()).isEqualTo(Scenario.SAVE); // the smaller loan
        assertThat(result.mainMonthly()).isEqualTo(eur(100));
        assertThat(result.results()).allMatch(Result::closeToBest); // about 100 € apart
        assertThat(result.results().getFirst().course().getFirst().wealth()).isEqualTo(eur(11_000 - 6_000));
        assertThat(result.results()).allSatisfy(r -> assertThat(r.overdrafts()).isEmpty());
    }

    @Test
    void theMonthlyAmountGoesToTheFirstMonthThenTheReserveThenIsSplit() {
        // Reserve target 1.200 €: February 500, March 500, April 200
        Result finance = result(compute(CAR, settings(0, 0, 0, 0), NOTHING), Scenario.FINANCE);

        assertThat(finance.phases())
                .containsExactly(
                        phase("2027-01", "2027-01", Map.of(FIRST, eur(500))),
                        phase("2027-02", "2027-03", Map.of(TO_RESERVE, eur(500))),
                        phase(
                                "2027-04",
                                "2027-04",
                                Map.of(TO_RESERVE, eur(200), FOR_CAR, eur(150), TO_DEPOT, eur(150))),
                        phase("2027-05", "2027-12", Map.of(FOR_CAR, eur(150), TO_DEPOT, eur(350))),
                        phase("2028-01", "2028-12", Map.of(Target.other(SAVINGS), eur(150), TO_DEPOT, eur(350))));
        assertThat(finance.finalPayment()).isEqualTo(eur(4_900));
        assertThat(finance.newLoan().amount()).isEqualTo(eur(4_900 - 9 * 150));
    }

    @Test
    void savingTakesTheSmallestAmountThatCoversTheFinalPayment() {
        // 9 months from April, only 300 € in April: 300 + 8 × 500 = 4.300 € at most
        Result tooLate = result(compute(CAR, settings(0, 0, 0, 0), NOTHING), Scenario.SAVE);
        assertThat(tooLate.savingsMonthly()).isEqualTo(eur(500));
        assertThat(tooLate.newLoan().amount()).isEqualTo(eur(600));

        // A year longer: 2.400 + 12 × 100 less to pay … 3.700 € over 21 months (April at most 300 €)
        Financing longer = financing("0", 600_000, 10_000, "2027-01-15", "2028-12-15");
        Result enough = result(compute(longer, settings(0, 0, 0, 0), NOTHING), Scenario.SAVE);
        assertThat(enough.savingsMonthly()).isEqualTo(eur(177)); // 3.700 / 21 = 176,19
        assertThat(enough.newLoan().amount()).isEqualTo(eur(0));

        Result own = result(compute(longer, settings(0, 0, 0, 0), choice(0, null, 0, 10_000L)), Scenario.SAVE);
        assertThat(own.savingsMonthly()).isEqualTo(eur(100));
        assertThat(own.newLoan().amount()).isEqualTo(eur(1_600));
    }

    @Test
    void investingWinsAtAHighReturnAndRepayingAtAHighInterestRate() {
        Choice once = choice(200_000, "2027-01-20", 0, null);
        Financing expensive = financing("12", 600_000, 10_000, "2027-01-15", "2028-12-15");
        assertThat(compute(expensive, settings(20, 0, 0, 0), once).best()).isEqualTo(Scenario.ONCE);

        Financing free = financing("0", 600_000, 10_000, "2027-01-15", "2028-12-15");
        assertThat(compute(free, settings(100, 0, 0, 0), once).best()).isEqualTo(Scenario.FINANCE);
    }

    @Test
    void sellingForAnExtraPaymentCostsTheTaxOnTheGainsAndTheFee() {
        // Broker: 4.000 € worth, 2.000 € paid in, so half of every sale is gain; 20 % tax = 10 % of the sale
        Result once =
                result(compute(CAR, settings(0, 200, 0, 10), choice(200_000, "2027-01-20", 0, null)), Scenario.ONCE);

        assertThat(once.fees()).isEqualTo(eur(20));
        assertThat(once.saleTax()).isEqualTo(ct(22_445)); // 2.020 / 0,9 − 2.020, sale rounded up
        assertThat(once.extraPayments()).singleElement().satisfies(e -> {
            assertThat(e.fromSource()).isEqualTo(eur(2_020));
            assertThat(e.fromMain()).isEqualTo(eur(0));
        });
        assertThat(once.finalPayment()).isEqualTo(eur(2_900));
        // The tax on the gains is owed either way, so only the fee makes the difference
        Result finance =
                result(compute(CAR, settings(0, 200, 0, 10), choice(200_000, "2027-01-20", 0, null)), Scenario.FINANCE);
        assertThat(finance.wealth()
                        .plus(finance.newLoan().interest())
                        .minus(once.wealth().plus(once.newLoan().interest()))
                        .cents())
                .isCloseTo(2_000L, within(10L));
    }

    @Test
    void yearlyPaymentsComeFromSavingsFirstAndMissingMoneyIsReported() {
        Financing longer = financing("0", 1_200_000, 10_000, "2027-01-15", "2029-12-15");
        Result yearly = result(
                compute(longer, settings(0, 0, 0, 0), choice(300_000, "2027-06-01", 200_000, null)), Scenario.YEARLY);

        assertThat(yearly.extraPayments())
                .extracting(RepaymentScenarios.Extra::date)
                .containsExactly(parse("2027-06-01"), parse("2028-06-01"), parse("2029-06-01"));
        assertThat(yearly.extraPayments().getFirst().fromSource()).isEqualTo(eur(3_000));
        assertThat(yearly.extraPayments().get(1).fromSavings().isPositive()).isTrue();
        assertThat(yearly.extraPayments())
                .allSatisfy(e -> assertThat(e.fromSavings().plus(e.fromSource()).plus(e.fromMain()))
                        .isEqualTo(e.amount().plus(e.fee())));

        Result tooMuch =
                result(compute(longer, settings(0, 0, 0, 0), choice(450_000, "2027-01-20", 0, null)), Scenario.ONCE);
        assertThat(tooMuch.extraPayments().getFirst().fromMain()).isEqualTo(eur(500));
    }

    @Test
    void withoutABalloonPaymentTheSavedInstallmentsGoToSavings() {
        Financing loan = financing("0", 240_000, 10_000, "2027-01-15", null); // 24 × 100 €
        RepaymentScenarios result = compute(loan, settings(0, 0, 0, 0), choice(120_000, "2027-02-01", 0, null));

        assertThat(result.results()).extracting(Result::scenario).containsExactly(Scenario.CONTINUE, Scenario.ONCE);
        assertThat(result.results())
                .extracting(Result::wealth)
                .containsOnly(result.results().getFirst().wealth());
        assertThat(result(result, Scenario.ONCE).payoffDate()).isEqualTo(parse("2027-12-15"));
        assertThat(result.results())
                .allSatisfy(r -> assertThat(r.newLoan().amount()).isEqualTo(eur(0)));
    }

    @Test
    void overdrawnAccountsAreNamed() {
        List<Projection.Movement> bill = new ArrayList<>(income());
        bill.add(new Projection.Movement("bafoeg", parse("2027-03-31"), GIRO, eur(-5_000)));
        Result r = RepaymentScenarios.compute(situation(CAR, bill), settings(0, 0, 0, 0), NOTHING)
                .results()
                .getFirst();
        assertThat(r.overdrafts()).singleElement().satisfies(o -> {
            assertThat(o.accountId()).isEqualTo(GIRO);
            assertThat(o.month()).isEqualTo(YearMonth.parse("2027-03"));
            assertThat(o.balance()).isEqualTo(eur(1_000 + 300 - 5_000));
        });
    }

    @Test
    void newLoanIsAnAnnuity() {
        Result finance = result(compute(CAR, settings(0, 0, 0, 0), NOTHING), Scenario.FINANCE);
        // 3.550 € at 6 % over 12 months: 305,54 € per month
        assertThat(finance.newLoan().installment().cents()).isBetween(30_553L, 30_554L);
        assertThat(finance.newLoan().interest().cents()).isBetween(11_635L, 11_650L);
    }

    @Test
    void theNewLoanIsComparedUntilItIsPaidOff() {
        // Three years: SAVE covers the balloon payment, FINANCE needs a loan at 6 %
        Financing longer = financing("0", 600_000, 10_000, "2027-01-15", "2028-12-15");
        RepaymentScenarios result = compute(longer, settings(20, 0, 0, 0), NOTHING);
        Result finance = result(result, Scenario.FINANCE);
        Result save = result(result, Scenario.SAVE);

        assertThat(result.horizon()).isEqualTo(parse("2029-12-31"));
        assertThat(finance.newLoan().amount().isPositive()).isTrue();
        assertThat(finance.payoffDate()).isEqualTo(parse("2029-12-15"));
        assertThat(save.payoffDate()).isEqualTo(parse("2028-12-15"));
        assertThat(result.best()).isEqualTo(Scenario.SAVE); // 2 % return doesn't pay for 6 % interest
        // without a loan its installment is invested, on top of the usual 350 €
        assertThat(save.phases().getLast())
                .isEqualTo(phase(
                        "2029-01",
                        "2029-12",
                        Map.of(
                                Target.other(SAVINGS),
                                eur(150),
                                TO_DEPOT,
                                eur(350).plus(finance.newLoan().installment()))));
    }

    @Test
    void everyMonthAddsUp() {
        Result finance = result(
                compute(CAR, settings(50, 200, 20, 10), choice(200_000, "2027-01-20", 0, null)), Scenario.FINANCE);

        assertThat(finance.course()).hasSize(1 + 24); // today, a year until the balloon payment, a year of the loan
        RepaymentScenarios.Point start = finance.course().getFirst();
        assertThat(start.balances())
                .containsExactly(eur(1_000), eur(0), eur(0), eur(0), eur(6_000), eur(4_000)); // as in situation()
        assertThat(start.gainsTax()).isEqualTo(eur(400));
        assertThat(start.debt()).isEqualTo(eur(6_000));
        RepaymentScenarios.Point balloon = finance.course().get(12);
        assertThat(balloon.debt()).isEqualTo(eur(0));
        assertThat(balloon.newLoan()).isEqualTo(finance.newLoan().amount());
        assertThat(finance.course().getLast().newLoan()).isEqualTo(eur(0));
        assertThat(finance.course())
                .allSatisfy(p -> assertThat(p.wealth())
                        .isEqualTo(Money.sum(p.balances())
                                .minus(p.gainsTax())
                                .minus(p.debt())
                                .minus(p.otherDebts())
                                .minus(p.newLoan())));
    }

    @Test
    void theSpendingAccountsTransfersAreGone() {
        List<Projection.Movement> movements = new ArrayList<>(income());
        List<RepaymentScenarios.Transfer> transfers = new ArrayList<>();
        for (int n = 0; n < 12; n++) {
            LocalDate date = parse("2027-01-05").plusMonths(n);
            movements.add(new Projection.Movement("out:" + n, date, GIRO, eur(-50)));
            movements.add(new Projection.Movement("in:" + n, date, SPENDING, eur(50)));
            transfers.add(new RepaymentScenarios.Transfer(SPENDING, YearMonth.from(date), eur(50)));
        }
        // paid from the pocket money, so it must not be counted twice
        movements.add(new Projection.Movement("bill", parse("2027-06-10"), SPENDING, eur(-60)));
        Situation s = situation(CAR, movements);
        List<Account> accounts = new ArrayList<>(s.accounts());
        accounts.add(new Account(SPENDING, AccountKind.CHECKING, eur(20), eur(20)));
        Situation pocketMoney = new Situation(
                s.today(),
                accounts,
                movements,
                transfers,
                List.of(),
                s.otherDebts(),
                s.financing(),
                s.stored(),
                null,
                null,
                1);

        RepaymentScenarios saved = RepaymentScenarios.compute(pocketMoney, settings(0, 0, 0, 0), NOTHING);
        RepaymentScenarios spent = RepaymentScenarios.compute(pocketMoney, settings(0, 0, 0, 0, SPENDING), NOTHING);

        assertThat(saved.results().getFirst().wealth())
                .isEqualTo(spent.results().getFirst().wealth().plus(eur(12 * 50 - 60)));
        assertThat(spent.results().getFirst().overdrafts())
                .extracting(Overdraft::accountId)
                .isEmpty();
        assertThat(spent.mainMonthly()).isEqualTo(eur(50)); // the transfer leaves the main account either way
        assertThat(spent.results().getFirst().phases().getFirst().amounts())
                .containsEntry(Target.other(SPENDING), eur(50));
        assertThatThrownBy(() -> settings(0, 0, 0, 0, SAVINGS)).hasMessageContaining("Konto zum Ausgeben");
    }

    @Test
    void moneyIsSetAsideEvenlyForAOneOffPayment() {
        // Reserve full in April; 1.990 € due in December: 200 € in April … 249 € would be exact for 8 months
        Result save = result(withOneOff(1_990, settings(0, 0, 0, 0), NOTHING), Scenario.SAVE);

        assertThat(save.phases().subList(2, 5))
                .containsExactly(
                        phase("2027-04", "2027-04", Map.of(TO_RESERVE, eur(200), FOR_LOAN, eur(249), FOR_CAR, eur(51))),
                        phase("2027-05", "2027-11", Map.of(FOR_LOAN, eur(249), FOR_CAR, eur(251))),
                        phase("2027-12", "2027-12", Map.of(FOR_CAR, eur(500))));
        assertThat(save.saved())
                .singleElement()
                .satisfies(s -> assertThat(s.saved()).isEqualTo(eur(1_990)));
        assertThat(save.overdrafts()).isEmpty();
        // the money set aside doesn't pay for the car: 51 + 7 × 251 + 500, and 2 € more than needed
        assertThat(save.newLoan().amount()).isEqualTo(eur(4_900 - 51 - 7 * 251 - 500));
    }

    @Test
    void whatIsMissingForAOneOffPaymentIsReported() {
        Result save = result(withOneOff(5_000, settings(0, 0, 0, 0), NOTHING), Scenario.SAVE);
        assertThat(save.saved())
                .singleElement()
                .satisfies(s -> assertThat(s.saved()).isEqualTo(eur(300 + 7 * 500)));
        assertThat(save.savingsMonthly()).isEqualTo(eur(500)); // only in December
    }

    @Test
    void savingForYearlyPaymentsStartsHighAndDropsOnceTheTightestOneIsPaid() {
        // Source is empty after the one-off, so 1.200 € per year have to be saved from April on
        Financing longer = financing("0", 1_300_000, 10_000, "2027-01-15", "2030-12-15");
        Result yearly = result(
                compute(longer, settings(0, 0, 0, 0), choice(400_000, "2027-01-20", 120_000, null)), Scenario.YEARLY);

        assertThat(yearly.extraPayments()).hasSize(4);
        assertThat(yearly.extraPayments())
                .allSatisfy(e -> assertThat(e.fromMain()).isEqualTo(eur(0)));
        // 10 months until January 2028, then 12 months each, then 11 months for a balloon payment of 700 €
        assertThat(yearly.phases().stream().map(p -> p.amounts().get(FOR_CAR)).filter(Objects::nonNull))
                .containsExactly(eur(120), eur(120), eur(100), eur(64));
        assertThat(yearly.newLoan().amount()).isEqualTo(eur(0));
    }

    private static RepaymentScenarios withOneOff(long euros, RepaymentSettings settings, Choice choice) {
        return withOneOff(euros, settings, choice, null);
    }

    private static RepaymentScenarios withOneOff(
            long euros, RepaymentSettings settings, Choice choice, RepaymentFunding funding) {
        List<Projection.Movement> movements = new ArrayList<>(income());
        movements.add(new Projection.Movement("one-off", parse("2027-12-10"), GIRO, eur(-euros)));
        Situation s = situation(CAR, movements);
        List<OneOff> oneOffs = List.of(new OneOff(9, "Darlehen", parse("2027-12-10"), eur(euros), GIRO, funding));
        return RepaymentScenarios.compute(
                new Situation(
                        s.today(),
                        s.accounts(),
                        movements,
                        List.of(),
                        oneOffs,
                        s.otherDebts(),
                        s.financing(),
                        s.stored(),
                        null,
                        null,
                        1),
                settings,
                choice);
    }

    @Test
    void existingMoneyPaysForAOneOffInsteadOfSaving() {
        RepaymentFunding broker = new RepaymentFunding(9, RepaymentFunding.Kind.EXISTING, BROKER);
        Result save = result(withOneOff(1_990, settings(0, 200, 0, 0), NOTHING, broker), Scenario.SAVE);

        assertThat(save.saved())
                .singleElement()
                .satisfies(s -> assertThat(s.saved()).isEqualTo(eur(1_990)));
        assertThat(save.phases())
                .noneMatch(p -> p.amounts().keySet().stream().anyMatch(t -> t.purpose() == Purpose.ONE_OFF));
        assertThat(save.saleTax().isPositive()).isTrue();
        assertThat(save.overdrafts()).isEmpty();

        // the depot is worth 4.000 € with 10 % tax on a sale: 3.600 € of 5.000 € arrive
        Result tooMuch = result(withOneOff(5_000, settings(0, 200, 0, 0), NOTHING, broker), Scenario.SAVE);
        assertThat(tooMuch.saved())
                .singleElement()
                .satisfies(s -> assertThat(s.saved()).isEqualTo(eur(3_600)));
    }

    @Test
    void anAccountOfItsOwnCountsWithWhatIsThere() {
        // 1.000 € are on the giro-like account already, so 990 € are left for April to November
        RepaymentFunding own = new RepaymentFunding(9, RepaymentFunding.Kind.SAVE, YEARLY_COSTS);
        Situation s = situation(CAR, income());
        List<Account> accounts = s.accounts().stream()
                .map(a -> a.id() == YEARLY_COSTS ? new Account(a.id(), a.kind(), eur(1_000), eur(1_000)) : a)
                .toList();
        List<Projection.Movement> movements = new ArrayList<>(income());
        movements.add(new Projection.Movement("one-off", parse("2027-12-10"), GIRO, eur(-1_990)));
        Result save = result(
                RepaymentScenarios.compute(
                        new Situation(
                                s.today(),
                                accounts,
                                movements,
                                List.of(),
                                List.of(new OneOff(9, "Darlehen", parse("2027-12-10"), eur(1_990), GIRO, own)),
                                s.otherDebts(),
                                s.financing(),
                                s.stored(),
                                null,
                                null,
                                1),
                        automatic(0),
                        NOTHING),
                Scenario.SAVE);

        Target target = new Target(Purpose.ONE_OFF, YEARLY_COSTS, 9L);
        List<RepaymentScenarios.Pot> pots = save.months().stream()
                .flatMap(m -> m.pots().stream())
                .filter(p -> p.target().equals(target))
                .toList();
        assertThat(pots.getFirst().balance()).isGreaterThanOrEqualTo(eur(1_000));
        assertThat(pots.getLast().balance()).isBetween(eur(1_990), eur(2_001)); // whole euros, rounded up
        assertThat(Money.sum(pots.stream().map(RepaymentScenarios.Pot::amount).toList()))
                .isBetween(eur(990), eur(1_001));
        assertThat(save.overdrafts()).isEmpty();
    }

    @Test
    void whatThePlanMovesExplainsEveryBalance() {
        // Depots without return: today's balances + what the app knows + living costs + payments + the plan's movements
        Financing longer = financing("0", 1_200_000, 10_000, "2027-01-15", "2028-12-15");
        Choice choice = choice(300_000, "2027-06-01", 100_000, null);
        for (Scenario scenario : List.of(Scenario.FINANCE, Scenario.SAVE, Scenario.ONCE, Scenario.YEARLY)) {
            Situation s = situation(longer, income());
            Result followed = RepaymentScenarios.follow(
                    s, settings(0, 200, 20, 10), choice, scenario, YearMonth.parse("2029-06"));
            Result compared = result(RepaymentScenarios.compute(s, settings(0, 200, 20, 10), choice), scenario);
            assertThat(followed.months().subList(0, 24))
                    .isEqualTo(compared.months().subList(0, 24));
            assertThat(followed.course()).hasSize(1 + 30);

            Financing withExtras = longer.withExtraPayments(choice.extraPayments(scenario, TODAY, parse("2028-12-15")));
            List<Projection.Movement> all = new ArrayList<>(s.movements());
            all.addAll(followed.movements());
            withExtras
                    .schedule(Map.of())
                    .rows()
                    .forEach(row -> all.add(new Projection.Movement(
                            "payment", row.dueDate(), GIRO, row.payment().negate())));
            for (int n = 0; n < 30; n++) {
                all.add(new Projection.Movement("living", parse("2027-01-20").plusMonths(n), GIRO, eur(-300)));
            }
            for (int n = 0; n < s.accounts().size(); n++) {
                Account account = s.accounts().get(n);
                int index = n;
                assertThat(followed.course())
                        .allSatisfy(point -> assertThat(account.balance()
                                        .plus(Money.sum(all.stream()
                                                .filter(m -> m.accountId() == account.id()
                                                        && !m.date().isAfter(point.date()))
                                                .map(Projection.Movement::amount)
                                                .toList())))
                                .as("%s: account %s on %s", scenario, account.id(), point.date())
                                .isEqualTo(point.balances().get(index)));
            }
        }
    }

    @Test
    void anAutomaticAmountIsWhatTheMonthLeaves() {
        // 1.000 − 300 living costs − 100 installment − 55 buffer = 545, rounded down; a bonus of 200 in February
        List<Projection.Movement> movements = new ArrayList<>(income());
        movements.add(new Projection.Movement("bonus", parse("2027-02-10"), GIRO, eur(200)));
        Result save =
                result(RepaymentScenarios.compute(situation(CAR, movements), automatic(55), NOTHING), Scenario.SAVE);

        assertThat(save.phases().subList(0, 3))
                .containsExactly(
                        phase("2027-01", "2027-01", Map.of(TO_RESERVE, eur(540))),
                        phase("2027-02", "2027-02", Map.of(TO_RESERVE, eur(660), FOR_CAR, eur(80))),
                        phase("2027-03", "2027-11", Map.of(FOR_CAR, eur(482), TO_DEPOT, eur(58))));
        assertThat(save.months().getFirst().left()).isEqualTo(eur(60));
        RepaymentScenarios.Month february = save.months().get(1);
        assertThat(february.pots())
                .containsExactly(
                        new RepaymentScenarios.Pot(TO_RESERVE, eur(660), eur(1_200)),
                        new RepaymentScenarios.Pot(FOR_CAR, eur(80), eur(80)));
        // 80 + 10 × 482 = the 4.900 € due in December; after the car is paid its installment is there to be put aside,
        // less what a new loan costs
        assertThat(save.months()).allSatisfy(m -> assertThat(m.left().cents()).isBetween(5_500L, 6_499L));
    }

    @Test
    void annualCostsArePaidFromTheirAccountAndNeverComeUpShort() {
        // 1.200 € every March: 400 € are there, so 800 € are needed by the transfers of January and February
        List<Projection.Movement> movements = new ArrayList<>(income());
        List<RepaymentScenarios.Bill> bills = new ArrayList<>();
        for (int year = 2027; year < 2031; year++) {
            LocalDate date = LocalDate.of(year, 3, 10);
            movements.add(new Projection.Movement("bill:" + year, date, GIRO, eur(-1_200)));
            bills.add(new RepaymentScenarios.Bill(date, eur(1_200)));
        }
        Situation s = situation(CAR, movements);
        List<Account> accounts = s.accounts().stream()
                .map(a -> a.id() == YEARLY_COSTS ? new Account(a.id(), a.kind(), eur(400), eur(400)) : a)
                .toList();
        Result save = result(
                RepaymentScenarios.compute(
                        new Situation(
                                s.today(),
                                accounts,
                                movements,
                                List.of(),
                                List.of(),
                                s.otherDebts(),
                                s.financing(),
                                s.stored(),
                                new RepaymentScenarios.AnnualCosts(YEARLY_COSTS, bills),
                                null,
                                1),
                        automatic(0),
                        NOTHING),
                Scenario.SAVE);

        Target annual = Target.other(YEARLY_COSTS);
        assertThat(save.months().subList(0, 5))
                .extracting(m -> m.pots().stream()
                        .filter(p -> p.target().equals(annual))
                        .findFirst()
                        .orElseThrow())
                .containsExactly(
                        new RepaymentScenarios.Pot(annual, eur(400), eur(800)),
                        new RepaymentScenarios.Pot(annual, eur(400), eur(1_200)),
                        new RepaymentScenarios.Pot(annual, eur(100), eur(100)),
                        new RepaymentScenarios.Pot(annual, eur(100), eur(200)),
                        new RepaymentScenarios.Pot(annual, eur(100), eur(300)));
        assertThat(save.months().get(2).annualCosts()).isEqualTo(eur(1_200));
        assertThat(save.overdrafts()).isEmpty();
        assertThat(save.phases().get(1).amounts()).containsEntry(TO_RESERVE, eur(500)); // March's bill costs nothing
    }

    @Test
    void theCurrentMonthCountsWhileItsTransfersAreOpen() {
        Situation s = situation(CAR, income());
        Situation open = new Situation(
                s.today(),
                s.accounts(),
                s.movements(),
                s.transfers(),
                s.oneOffs(),
                s.otherDebts(),
                s.financing(),
                s.stored(),
                null,
                eur(307),
                1);
        Result save = result(RepaymentScenarios.compute(open, automatic(0), NOTHING), Scenario.SAVE);
        assertThat(save.months().getFirst().month()).isEqualTo(YearMonth.parse("2026-12"));
        assertThat(save.phases().getFirst()).isEqualTo(phase("2026-12", "2026-12", Map.of(TO_RESERVE, eur(300))));
        assertThat(save.months().getFirst().left()).isEqualTo(eur(7));

        Result fixed = result(RepaymentScenarios.compute(open, settings(0, 0, 0, 0), NOTHING), Scenario.SAVE);
        assertThat(fixed.months().getFirst().month()).isEqualTo(YearMonth.parse("2027-01"));
    }

    @Test
    void rules() {
        Financing once = financing("0", 600_000, 0, "2027-12-15", "2027-12-15");
        assertThatThrownBy(() -> compute(once, settings(0, 0, 0, 0), NOTHING)).hasMessageContaining("Einmalzahlung");
        assertThatThrownBy(() -> compute(CAR, settings(0, 0, 0, 0), choice(100, "2028-01-01", 0, null)))
                .hasMessageContaining("schon abbezahlt");
        Financing manual = CAR.withExtraPayments(List.of(new FinancingExtraPayment(parse("2027-05-01"), eur(100))));
        assertThatThrownBy(() -> compute(manual, settings(0, 0, 0, 0), choice(100, "2027-05-01", 0, null)))
                .hasMessageContaining("schon eine Sondertilgung geplant");
        assertThatThrownBy(() -> new Choice(null, eur(1), parse("2027-05-01"), eur(0), null))
                .hasMessageContaining("Konto");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private static RepaymentScenarios compute(Financing financing, RepaymentSettings settings, Choice choice) {
        return RepaymentScenarios.compute(situation(financing, income()), settings, choice);
    }

    private static Situation situation(Financing financing, List<Projection.Movement> movements) {
        return new Situation(
                TODAY,
                List.of(
                        new Account(GIRO, AccountKind.CHECKING, eur(1_000), eur(1_000)),
                        new Account(RESERVE, AccountKind.SAVINGS, eur(0), eur(0)),
                        new Account(SAVINGS, AccountKind.SAVINGS, eur(0), eur(0)),
                        new Account(YEARLY_COSTS, AccountKind.SAVINGS, eur(0), eur(0)),
                        new Account(DEPOT, AccountKind.BROKERAGE, eur(6_000), eur(6_000)),
                        new Account(BROKER, AccountKind.BROKERAGE, eur(4_000), eur(2_000))),
                movements,
                List.of(),
                List.of(),
                date -> Money.ZERO,
                financing,
                Map.of(),
                null,
                null,
                1);
    }

    private static List<Projection.Movement> income() {
        List<Projection.Movement> result = new ArrayList<>();
        for (int n = 0; n < 48; n++) {
            LocalDate date = parse("2027-01-01").plusMonths(n);
            result.add(new Projection.Movement("salary:" + n, date, GIRO, eur(1_000)));
        }
        return result;
    }

    private static RepaymentSettings settings(int returnPermille, int tax, int savings, int fee) {
        return settings(returnPermille, tax, savings, fee, null);
    }

    private static RepaymentSettings settings(int returnPermille, int tax, int savings, int fee, Long spending) {
        return settings(eur(500), 0, returnPermille, tax, savings, fee, spending);
    }

    private static RepaymentSettings automatic(long buffer) {
        return settings(null, buffer, 0, 0, 0, 0, null);
    }

    private static RepaymentSettings settings(
            Money monthly, long buffer, int returnPermille, int tax, int savings, int fee, Long spending) {
        boolean automatic = monthly == null;
        return new RepaymentSettings(
                GIRO,
                monthly,
                eur(buffer),
                automatic ? null : YEARLY_COSTS,
                automatic ? null : YearMonth.parse("2027-01"),
                RESERVE,
                eur(1_200),
                SAVINGS,
                DEPOT,
                eur(150),
                eur(300),
                spending,
                returnPermille,
                tax,
                savings,
                fee,
                60,
                12);
    }

    private static Choice choice(long once, String date, long yearly, Long savings) {
        return new Choice(
                BROKER, ct(once), date == null ? null : parse(date), ct(yearly), savings == null ? null : ct(savings));
    }

    private static RepaymentScenarios.Phase phase(String from, String to, Map<Target, Money> amounts) {
        return new RepaymentScenarios.Phase(YearMonth.parse(from), YearMonth.parse(to), amounts);
    }

    private static Result result(RepaymentScenarios scenarios, Scenario scenario) {
        return scenarios.results().stream()
                .filter(r -> r.scenario() == scenario)
                .findFirst()
                .orElseThrow();
    }

    private static Financing financing(String rate, long principal, long installment, String first, String last) {
        return new Financing(
                1,
                "Auto",
                GIRO,
                1,
                ct(principal),
                parse(first),
                last == null ? null : parse(last),
                parse("2026-01-01"),
                null,
                null,
                List.of(new FinancingTerms(parse(first), new BigDecimal(rate), ct(installment), false)),
                List.of(),
                List.of());
    }

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    private static Money ct(long cents) {
        return Money.ofCents(cents);
    }
}
