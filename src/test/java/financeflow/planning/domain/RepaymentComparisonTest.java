package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.planning.domain.RepaymentComparison.Input;
import financeflow.planning.domain.RepaymentComparison.Kind;
import financeflow.planning.domain.RepaymentComparison.Variant;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Keep, save or repay (ADR-0014) with fictional figures; pure domain code, no database. */
class RepaymentComparisonTest {

    /** 10.000 € without interest, due once exactly 365 days after 2027-01-01. */
    private static final Financing ONE_OFF = financing(1_000_000, "0", 0, "2028-01-01", "2028-01-01");

    /** 20.000 € at 6 %, 200 € per month, balloon payment after two years. */
    private static final Financing CAR = financing(2_000_000, "6", 20_000, "2027-01-01", "2028-12-01");

    @Test
    void handComputedYearWithTaxesAndFee() {
        // 1.010 €, 10 % return, 20 % tax on gains, 2 % savings, 1 % fee
        RepaymentComparison result =
                compare(ONE_OFF, new Input(eur(1_010), parse("2027-01-01"), eur(0), 10, 100, 20, 200));

        assertThat(result.horizon()).isEqualTo(parse("2028-01-01"));
        assertThat(variant(result, Kind.KEEP).endValue()).isEqualTo(ct(109_080)); // 1.010 + 101 − 20,20
        assertThat(variant(result, Kind.SAVINGS).endValue()).isEqualTo(ct(103_020));
        assertThat(variant(result, Kind.REPAY).endValue()).isEqualTo(eur(1_000)); // no interest to save
        assertThat(result.repayment().amount()).isEqualTo(eur(1_000));
        assertThat(result.repayment().fee()).isEqualTo(eur(10));
        assertThat(result.best()).isEqualTo(Kind.KEEP);
        assertThat(variant(result, Kind.SAVINGS).differenceToKeep()).isEqualTo(ct(-6_060));
        assertThat(result.breakEvenPermille()).isEqualTo(-10); // 1.000 / 1.010 − 1
    }

    @Test
    void saleTaxIsDueNowWhenSellingAndAtTheEndWhenKeeping() {
        RepaymentComparison result = compare(ONE_OFF, new Input(eur(1_000), parse("2027-01-01"), eur(100), 0, 0, 0, 0));

        assertThat(result.variants()).extracting(Variant::endValue).containsOnly(eur(900));
        assertThat(result.variants()).extracting(Variant::available).containsExactly(eur(1_000), eur(900), eur(0));
        assertThat(result.best()).isEqualTo(Kind.KEEP); // a tie: the money stays available
        assertThat(result.breakEvenPermille()).isZero();
    }

    @Test
    void repayingLowersTheBalloonPaymentByThePrincipalAndItsInterest() {
        RepaymentComparison result = compare(CAR, new Input(eur(5_000), parse("2027-12-01"), eur(0), 0, 0, 0, 0));

        // The rates stay the same, so all of it shows up in the balloon payment: 5.000 × 1,005^12 = 5.308,39
        Money less =
                result.repayment().lastPaymentBefore().minus(result.repayment().lastPaymentAfter());
        assertThat(less.cents()).isBetween(530_836L, 530_842L);
        assertThat(variant(result, Kind.REPAY).endValue()).isEqualTo(less);
        assertThat(result.repayment().interestSaved()).isEqualTo(less.minus(eur(5_000)));
        assertThat(result.repayment().payoffDate()).isEqualTo(result.horizon());
        assertThat(result.best()).isEqualTo(Kind.REPAY);
        assertThat(result.breakEvenPermille()).isEqualTo(62); // 366 days to 2028-12-01
    }

    @Test
    void keepingAtTheBreakEvenReturnIsWorthAsMuchAsRepaying() {
        Input input = new Input(eur(5_000), parse("2027-02-15"), eur(50), 10, 0, 15, 185);
        int breakEven = compare(CAR, input).breakEvenPermille();

        assertThat(repayAdvantage(input, breakEven - 1)).isPositive();
        assertThat(repayAdvantage(input, breakEven + 1)).isNegative();
    }

    @Test
    void withoutABalloonPaymentTheSavedRatesGoToTheSavingsAccount() {
        // 0 %, 10 rates of 100 €; 300 € in February save the last three, on 08-01, 09-01 and 10-01
        Financing phone = financing(100_000, "0", 10_000, "2027-01-01", null);
        RepaymentComparison result = compare(phone, new Input(eur(300), parse("2027-02-15"), eur(0), 0, 0, 100, 0));

        assertThat(result.horizon()).isEqualTo(parse("2027-10-01"));
        assertThat(result.repayment().payoffDate()).isEqualTo(parse("2027-07-01"));
        // 100 × (1,1^(61/365) + 1,1^(30/365) + 1)
        assertThat(variant(result, Kind.REPAY).endValue()).isEqualTo(ct(10_161 + 10_079 + 10_000));
    }

    @Test
    void moreThanTheRemainingDebtLeavesTheRestAvailable() {
        Financing small = financing(100_000, "0", 10_000, "2027-01-01", null);
        RepaymentComparison result = compare(small, new Input(eur(2_000), parse("2027-02-15"), eur(0), 10, 0, 0, 0));

        assertThat(result.repayment().amount()).isEqualTo(eur(800));
        assertThat(result.repayment().fee()).isEqualTo(eur(8));
        assertThat(result.repayment().leftover()).isEqualTo(eur(1_192));
        assertThat(result.repayment().lastPaymentAfter()).isEqualTo(Money.ZERO);
        assertThat(variant(result, Kind.REPAY).available()).isEqualTo(eur(1_192));
        assertThat(variant(result, Kind.REPAY).endValue()).isEqualTo(eur(1_992)); // only the fee is lost
    }

    @Test
    void aLossIsNotTaxed() {
        RepaymentComparison result =
                compare(ONE_OFF, new Input(eur(1_000), parse("2027-01-01"), eur(0), 0, -100, 0, 250));

        assertThat(variant(result, Kind.KEEP).endValue()).isEqualTo(eur(900));
    }

    @Test
    void invalidQuestionsAreRefused() {
        assertThatThrownBy(() -> new Input(eur(100), parse("2027-01-01"), eur(100), 0, 0, 0, 0))
                .isInstanceOf(FinancingRuleViolation.class)
                .hasMessageContaining("kleiner als der Betrag");
        Input tooLate = new Input(eur(100), parse("2029-01-01"), eur(0), 0, 0, 0, 0);
        assertThatThrownBy(() -> compare(CAR, tooLate)).hasMessageContaining("schon abbezahlt");
        Input taken = new Input(eur(100), parse("2027-06-15"), eur(0), 0, 0, 0, 0);
        Financing planned = CAR.withExtraPayment(new FinancingExtraPayment(parse("2027-06-15"), eur(50)));
        assertThatThrownBy(() -> compare(planned, taken)).hasMessageContaining("schon eine Sondertilgung geplant");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private static long repayAdvantage(Input i, int returnPermille) {
        Input input = new Input(
                i.amount(),
                i.date(),
                i.saleTax(),
                i.feePermille(),
                returnPermille,
                i.savingsPermille(),
                i.gainsTaxPermille());
        return variant(compare(CAR, input), Kind.REPAY).differenceToKeep().cents();
    }

    private static RepaymentComparison compare(Financing financing, Input input) {
        return RepaymentComparison.compute(financing, Map.of(), input);
    }

    private static Variant variant(RepaymentComparison result, Kind kind) {
        return result.variants().stream()
                .filter(v -> v.kind() == kind)
                .findFirst()
                .orElseThrow();
    }

    private static Money eur(long euros) {
        return Money.ofCents(euros * 100);
    }

    private static Money ct(long cents) {
        return Money.ofCents(cents);
    }

    private static Financing financing(long principal, String rate, long installment, String first, String last) {
        LocalDate start = parse(first);
        return new Financing(
                1,
                "Kredit",
                1,
                2,
                Money.ofCents(principal),
                start,
                last == null ? null : parse(last),
                parse("2020-01-01"),
                null,
                null,
                List.of(new FinancingTerms(start, new BigDecimal(rate), Money.ofCents(installment), false)),
                List.of(),
                List.of());
    }
}
