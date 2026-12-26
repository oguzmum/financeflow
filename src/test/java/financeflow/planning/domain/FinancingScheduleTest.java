package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The schedule calculation (ADR-0010 §2): pure domain code, no database. */
class FinancingScheduleTest {

    private static final LocalDate BOOK_FROM = parse("2020-01-01");

    @Test
    void zeroPercentFinancingPaysTheSameRateWithoutInterest() {
        FinancingSchedule schedule = schedule(financing(118_800, "0", 4_950, "2025-06-15", null));

        assertThat(schedule.rows()).hasSize(24);
        assertThat(schedule.rows()).allSatisfy(r -> {
            assertThat(r.payment()).isEqualTo(Money.ofCents(4_950));
            assertThat(r.interest()).isEqualTo(Money.ZERO);
        });
        assertThat(schedule.totalInterest()).isEqualTo(Money.ZERO);
        assertThat(schedule.payoffDate()).isEqualTo(parse("2027-05-15"));
        assertThat(schedule.rows().getLast().last()).isTrue();
        assertThat(schedule.rows().getLast().balloon()).isFalse();
    }

    /**
     * 10.000 € at 6,000 % with 200 € per month, as a bank's Tilgungsplan prints it (interest = remaining × 0,5 %,
     * rounded half-up per month): 50,00 / 150,00 → 9.850,00; 49,25 / 150,75 → 9.699,25; 48,50 / 151,50 → 9.547,75.
     */
    @Test
    void annuityMatchesTheBankScheduleToTheCent() {
        FinancingSchedule schedule = schedule(financing(1_000_000, "6", 20_000, "2026-01-01", null));
        List<FinancingSchedule.Row> rows = schedule.rows();

        assertRow(rows.get(0), "2026-01-01", 20_000, 5_000, 15_000, 985_000);
        assertRow(rows.get(1), "2026-02-01", 20_000, 4_925, 15_075, 969_925);
        assertRow(rows.get(2), "2026-03-01", 20_000, 4_850, 15_150, 954_775);
        assertRow(rows.get(3), "2026-04-01", 20_000, 4_774, 15_226, 939_549); // 4.773,875 → 47,74

        // The principal parts add up to the principal exactly; every payment = interest + principal
        assertThat(Money.sum(rows.stream().map(FinancingSchedule.Row::principal).toList()))
                .isEqualTo(Money.ofCents(1_000_000));
        assertThat(rows)
                .allSatisfy(r -> assertThat(r.interest().plus(r.principal())).isEqualTo(r.payment()));
        assertThat(rows).hasSize(58);
        assertThat(rows.getLast().remaining()).isEqualTo(Money.ZERO);
    }

    @Test
    void lastRateIsSmallerThanTheInstallment() {
        FinancingSchedule schedule = schedule(financing(100_000, "0", 30_000, "2026-01-10", null));

        assertThat(schedule.rows())
                .extracting(r -> r.payment().cents())
                .containsExactly(30_000L, 30_000L, 30_000L, 10_000L);
        assertThat(schedule.rows().getLast().last()).isTrue();
    }

    @Test
    void balloonPaymentPaysTheRestOnTheLastDueDate() {
        Financing car = financing(2_400_000, "4.99", 29_900, "2025-03-01", parse("2029-02-01"));
        FinancingSchedule schedule = schedule(car);

        assertThat(schedule.rows()).hasSize(48);
        FinancingSchedule.Row balloon = schedule.rows().getLast();
        FinancingSchedule.Row before = schedule.rows().get(46);
        assertThat(balloon.dueDate()).isEqualTo(parse("2029-02-01"));
        assertThat(balloon.balloon()).isTrue();
        assertThat(balloon.payment()).isEqualTo(before.remaining().plus(balloon.interest()));
        assertThat(balloon.payment().cents()).isGreaterThan(1_000_000);
        assertThat(schedule.balloon()).contains(balloon);
        assertThat(balloon.remaining()).isEqualTo(Money.ZERO);
    }

    @Test
    void dueDatesFollowTheMonthEndRuleFromTheAnchor() {
        FinancingSchedule schedule = schedule(financing(100_000, "0", 20_000, "2026-01-31", null));

        assertThat(schedule.rows())
                .extracting(FinancingSchedule.Row::dueDate)
                .containsExactly(
                        parse("2026-01-31"),
                        parse("2026-02-28"),
                        parse("2026-03-31"),
                        parse("2026-04-30"),
                        parse("2026-05-31"));
    }

    @Test
    void termsChangeMidTermIncludingAnAssumedFollowUpRate() {
        Financing mortgage = new Financing(
                1,
                "Baufinanzierung",
                1,
                2,
                Money.ofCents(10_000_000),
                parse("2026-01-30"),
                null,
                BOOK_FROM,
                null,
                null,
                List.of(terms("2026-01-30", "3.6", 60_000, false), terms("2027-01-30", "4", 70_000, true)),
                List.of(),
                List.of());
        FinancingSchedule schedule = schedule(mortgage);

        FinancingSchedule.Row lastFixed = schedule.rows().get(11);
        FinancingSchedule.Row firstAssumed = schedule.rows().get(12);
        assertThat(lastFixed.dueDate()).isEqualTo(parse("2026-12-30"));
        assertThat(lastFixed.assumed()).isFalse();
        assertThat(lastFixed.payment()).isEqualTo(Money.ofCents(60_000));
        assertThat(firstAssumed.dueDate()).isEqualTo(parse("2027-01-30"));
        assertThat(firstAssumed.assumed()).isTrue();
        assertThat(firstAssumed.payment()).isEqualTo(Money.ofCents(70_000));
        assertThat(firstAssumed.interest())
                .isEqualTo(FinancingSchedule.interest(lastFixed.remaining(), new BigDecimal("4")));
        assertThat(schedule.hasAssumption()).isTrue();
    }

    @Test
    void extraPaymentShortensTheTermWithTheSameInstallment() {
        Financing plain = financing(1_000_000, "6", 20_000, "2026-01-01", null);
        Financing withExtra = withExtras(plain, new FinancingExtraPayment(parse("2026-06-15"), Money.ofCents(300_000)));

        FinancingSchedule without = schedule(plain);
        FinancingSchedule with = schedule(withExtra);

        assertThat(with.rows().stream()
                        .filter(r -> r.kind() == PaymentKind.INSTALLMENT)
                        .count())
                .isLessThan(without.rows().size());
        FinancingSchedule.Row extra = with.rows().stream()
                .filter(r -> r.kind() == PaymentKind.EXTRA)
                .findFirst()
                .orElseThrow();
        FinancingSchedule.Row june = with.rows().get(5);
        assertThat(june.dueDate()).isEqualTo(parse("2026-06-01"));
        assertThat(extra.remaining()).isEqualTo(june.remaining().minus(Money.ofCents(300_000)));
        assertThat(with.rows().get(6)).isEqualTo(extra);
        assertThat(with.rows().get(7).payment()).isEqualTo(Money.ofCents(20_000));
    }

    @Test
    void extraPaymentIsCappedAtTheRemainingDebt() {
        Financing f = withExtras(
                financing(100_000, "0", 30_000, "2026-01-10", null),
                new FinancingExtraPayment(parse("2026-02-10"), Money.ofCents(1_000_000)));
        FinancingSchedule schedule = schedule(f);

        FinancingSchedule.Row extra = schedule.rows().getLast();
        assertThat(extra.kind()).isEqualTo(PaymentKind.EXTRA);
        assertThat(extra.payment()).isEqualTo(Money.ofCents(40_000));
        assertThat(extra.last()).isTrue();
        assertThat(schedule.payoffDate()).isEqualTo(parse("2026-02-10"));
    }

    @Test
    void balanceCheckResetsTheRemainingDebt() {
        Financing plain = financing(1_000_000, "6", 20_000, "2026-01-01", null);
        Financing checked = new Financing(
                plain.id(),
                plain.name(),
                1,
                2,
                plain.principal(),
                plain.firstDueDate(),
                null,
                BOOK_FROM,
                null,
                null,
                plain.terms(),
                List.of(),
                List.of(new BalanceCheck(parse("2026-03-01"), Money.ofCents(960_000))));
        FinancingSchedule schedule = schedule(checked);

        // The check on 01.03. applies before the payment of that day
        assertRow(schedule.rows().get(2), "2026-03-01", 20_000, 4_800, 15_200, 944_800);
        assertThat(schedule.computedAtChecks()).containsEntry(parse("2026-03-01"), Money.ofCents(969_925));
        assertThat(schedule.remainingOn(parse("2026-03-01"))).isEqualTo(Money.ofCents(944_800));
        assertThat(schedule.remainingOn(parse("2026-02-15"))).isEqualTo(Money.ofCents(969_925));
    }

    @Test
    void skippedPaymentAddsTheInterestToTheRemainingDebt() {
        Financing f = financing(1_000_000, "6", 20_000, "2026-01-01", null);
        Map<StoredPayment.Key, StoredPayment> stored = Map.of(
                new StoredPayment.Key(parse("2026-02-01"), PaymentKind.INSTALLMENT),
                new StoredPayment(1, parse("2026-02-01"), PaymentKind.INSTALLMENT, OccurrenceStatus.SKIPPED, null));
        FinancingSchedule schedule = f.schedule(stored);

        FinancingSchedule.Row skipped = schedule.rows().get(1);
        assertThat(skipped.status()).isEqualTo(OccurrenceStatus.SKIPPED);
        assertThat(skipped.interest()).isEqualTo(Money.ofCents(4_925));
        assertThat(skipped.principal()).isEqualTo(Money.ofCents(-4_925));
        assertThat(skipped.remaining()).isEqualTo(Money.ofCents(989_925));
        assertRow(schedule.rows().get(2), "2026-03-01", 20_000, 4_950, 15_050, 974_875);
        assertThat(schedule.rows().size()).isGreaterThan(schedule(f).rows().size());
    }

    @Test
    void installmentThatDoesNotCoverTheInterestIsRejected() {
        assertThatThrownBy(() -> schedule(financing(1_000_000, "6", 4_000, "2026-01-01", null)))
                .isInstanceOf(FinancingRuleViolation.class)
                .hasMessageStartingWith("Rate deckt die Zinsen nicht")
                .extracting(e -> ((FinancingRuleViolation) e).rule())
                .isEqualTo(FinancingRuleViolation.Rule.INSTALLMENT_TOO_LOW);
        // exactly the interest: no progress either
        assertThatThrownBy(() -> schedule(financing(1_000_000, "6", 5_000, "2026-01-01", null)))
                .isInstanceOf(FinancingRuleViolation.class);
    }

    @Test
    void paymentsBeforeBookFromAreNotBooked() {
        Financing f = new Financing(
                1,
                "Handy",
                1,
                2,
                Money.ofCents(118_800),
                parse("2026-01-15"),
                null,
                parse("2026-03-01"),
                null,
                null,
                List.of(terms("2026-01-15", "0", 4_950, false)),
                List.of(),
                List.of());
        FinancingSchedule schedule = f.schedule(Map.of());

        assertThat(schedule.rows().get(1).status()).isEqualTo(OccurrenceStatus.NOT_BOOKED);
        assertThat(schedule.rows().get(2).status()).isEqualTo(OccurrenceStatus.PLANNED);
    }

    @Test
    void newFinancingWithFixedRatePeriodCreatesAnAssumedTermsVersion() {
        NewFinancing input = new NewFinancing(
                "Baufinanzierung",
                1,
                2,
                Money.ofCents(28_000_000),
                new BigDecimal("3.6"),
                Money.ofCents(126_000),
                parse("2024-06-30"),
                null,
                parse("2034-05-30"),
                new BigDecimal("4"),
                null,
                null);
        Financing f = input.toFinancing(0, parse("2026-11-25"));

        assertThat(f.terms()).hasSize(2);
        assertThat(f.terms().get(1).validFrom()).isEqualTo(parse("2034-06-30"));
        assertThat(f.terms().get(1).assumed()).isTrue();

        assertThatThrownBy(() -> new NewFinancing(
                                "Auto",
                                1,
                                2,
                                Money.ofCents(100_000),
                                BigDecimal.ONE,
                                Money.ofCents(10_000),
                                parse("2026-01-31"),
                                parse("2026-03-15"),
                                null,
                                null,
                                null,
                                null)
                        .toFinancing(0, parse("2026-01-01")))
                .isInstanceOf(FinancingRuleViolation.class)
                .hasMessageContaining("Ratentermin");
    }

    @Test
    void oneOffPaymentPaysEverythingOnItsDay() {
        Financing bafoeg = oneOff("0", "2027-09-30", "2027-09-30").toFinancing(1, parse("2026-12-26"));
        FinancingSchedule schedule = schedule(bafoeg);

        assertThat(bafoeg.isOneOff()).isTrue();
        assertThat(schedule.rows()).hasSize(1);
        assertRow(schedule.rows().getFirst(), "2027-09-30", 790_000, 0, 790_000, 0);
        assertThat(schedule.remainingOn(parse("2027-09-29"))).isEqualTo(Money.ofCents(790_000));

        // an extra payment before it lowers it
        FinancingSchedule reduced =
                schedule(withExtras(bafoeg, new FinancingExtraPayment(parse("2027-03-01"), Money.ofCents(200_000))));
        assertThat(reduced.rows()).extracting(r -> r.payment().cents()).containsExactly(200_000L, 590_000L);
    }

    @Test
    void oneOffPaymentNeedsOneFutureDateAndNoInterest() {
        assertThatThrownBy(() -> oneOff("0", "2027-09-30", null)).hasMessageContaining("Einmalzahlung");
        assertThatThrownBy(() -> oneOff("0", "2027-09-30", "2027-10-30")).hasMessageContaining("Einmalzahlung");
        assertThatThrownBy(() -> oneOff("1", "2027-09-30", "2027-09-30")).hasMessageContaining("Sollzins");
        NewFinancing past = oneOff("0", "2026-12-25", "2026-12-25");
        assertThatThrownBy(() -> past.toFinancing(1, parse("2026-12-26"))).hasMessageContaining("Vergangenheit");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private static Financing financing(long principal, String rate, long installment, String first, LocalDate last) {
        return new Financing(
                1,
                "Kredit",
                1,
                2,
                Money.ofCents(principal),
                parse(first),
                last,
                BOOK_FROM,
                null,
                null,
                List.of(terms(first, rate, installment, false)),
                List.of(),
                List.of());
    }

    private static NewFinancing oneOff(String rate, String first, String last) {
        return new NewFinancing(
                "BAföG",
                1,
                2,
                Money.ofCents(790_000),
                new BigDecimal(rate),
                Money.ZERO,
                parse(first),
                last == null ? null : parse(last),
                null,
                null,
                null,
                null);
    }

    private static Financing withExtras(Financing f, FinancingExtraPayment... extras) {
        return new Financing(
                f.id(),
                f.name(),
                f.accountId(),
                f.categoryId(),
                f.principal(),
                f.firstDueDate(),
                f.lastDueDate(),
                f.bookFrom(),
                f.note(),
                null,
                f.terms(),
                List.of(extras),
                f.balanceChecks());
    }

    private static FinancingTerms terms(String from, String rate, long installment, boolean assumed) {
        return new FinancingTerms(parse(from), new BigDecimal(rate), Money.ofCents(installment), assumed);
    }

    private static FinancingSchedule schedule(Financing f) {
        return f.schedule(Map.of());
    }

    private static void assertRow(
            FinancingSchedule.Row row, String date, long payment, long interest, long principal, long remaining) {
        assertThat(row.dueDate()).isEqualTo(parse(date));
        assertThat(row.payment()).isEqualTo(Money.ofCents(payment));
        assertThat(row.interest()).isEqualTo(Money.ofCents(interest));
        assertThat(row.principal()).isEqualTo(Money.ofCents(principal));
        assertThat(row.remaining()).isEqualTo(Money.ofCents(remaining));
    }
}
