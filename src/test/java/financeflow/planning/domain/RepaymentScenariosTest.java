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
                s.today(), accounts, movements, transfers, List.of(), s.otherDebts(), s.financing(), s.stored());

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
        List<Projection.Movement> movements = new ArrayList<>(income());
        movements.add(new Projection.Movement("one-off", parse("2027-12-10"), GIRO, eur(-euros)));
        Situation s = situation(CAR, movements);
        List<OneOff> oneOffs = List.of(new OneOff(9, "Darlehen", parse("2027-12-10"), eur(euros), GIRO));
        return RepaymentScenarios.compute(
                new Situation(
                        s.today(),
                        s.accounts(),
                        movements,
                        List.of(),
                        oneOffs,
                        s.otherDebts(),
                        s.financing(),
                        s.stored()),
                settings,
                choice);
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
                Map.of());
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
        return new RepaymentSettings(
                GIRO,
                eur(500),
                YEARLY_COSTS,
                YearMonth.parse("2027-01"),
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
