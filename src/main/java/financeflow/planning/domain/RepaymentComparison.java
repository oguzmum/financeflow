package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * What becomes of an invested amount until a financing is paid off (ADR-0014, WP-56): keep it invested, move it to a
 * savings account, or repay the financing early. Computed on request, nothing is stored.
 *
 * <p>All three end on the same day, the payoff date <em>without</em> the extra payment, and are worth what is left in
 * cash then. Repaying is worth every later payment it saves, put into the savings account on the day it would have been
 * due.
 *
 * @param horizon the payoff date without the extra payment
 * @param variants keep, savings, repay
 * @param best the variant with the highest end value; on a tie the one that keeps more money available
 * @param breakEvenPermille the return p.a. in ‰ at which keeping is worth as much as repaying; {@code null} if there is
 *     none in a sensible range
 */
public record RepaymentComparison(
        LocalDate horizon, List<Variant> variants, Kind best, Repayment repayment, Integer breakEvenPermille) {

    /** Outside of −99,9 % to 1000 % p.a. a break-even return says nothing (very short terms). */
    private static final double MIN_BREAK_EVEN = -0.999;

    private static final double MAX_BREAK_EVEN = 10;

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    public enum Kind {
        KEEP,
        SAVINGS,
        REPAY
    }

    /**
     * The question.
     *
     * @param amount value of the investment on {@code date}
     * @param date when it is sold or repaid
     * @param saleTax tax on the gains so far; due on {@code date} when selling, at the end when keeping
     * @param feePermille the bank's fee for the early repayment, ‰ of the repaid amount
     * @param returnPermille expected return of the investment p.a.
     * @param savingsPermille interest of the savings account p.a.
     * @param gainsTaxPermille tax on the investment's gains from {@code date} on
     */
    public record Input(
            Money amount,
            LocalDate date,
            Money saleTax,
            int feePermille,
            int returnPermille,
            int savingsPermille,
            int gainsTaxPermille) {

        public Input {
            require(amount != null && amount.isPositive(), "Der Betrag muss größer als 0 sein.");
            require(date != null, "Das Datum fehlt.");
            require(saleTax != null && !saleTax.isNegative(), "Die Steuer darf nicht negativ sein.");
            require(saleTax.compareTo(amount) < 0, "Die Steuer muss kleiner als der Betrag sein.");
            require(feePermille >= 0 && feePermille <= 100, "Die Gebühr muss zwischen 0 und 10 % liegen.");
            require(returnPermille >= -200 && returnPermille <= 200, "Die Rendite muss zwischen −20 und 20 % liegen.");
            require(
                    savingsPermille >= 0 && savingsPermille <= 200,
                    "Der Tagesgeldzins muss zwischen 0 und 20 % liegen.");
            require(
                    gainsTaxPermille >= 0 && gainsTaxPermille <= 500,
                    "Die Steuer auf Gewinne muss zwischen 0 und 50 % liegen.");
        }
    }

    /**
     * @param endValue cash on the horizon
     * @param differenceToKeep end value − end value of {@link Kind#KEEP}
     * @param available what can still be spent right after {@code date}
     */
    public record Variant(Kind kind, Money endValue, Money differenceToKeep, Money available) {}

    /**
     * The extra payment behind {@link Kind#REPAY}.
     *
     * @param amount reduces the remaining debt; amount + fee + leftover = the invested amount − the sale tax
     * @param leftover what the financing doesn't need (the remaining debt was smaller)
     * @param interestSaved over the rest of the term
     * @param lastPaymentBefore the last payment (e.g. the balloon payment) without the extra payment
     * @param lastPaymentAfter the last regular payment with it; zero if the extra payment pays the financing off
     */
    public record Repayment(
            Money amount,
            Money fee,
            Money leftover,
            Money interestSaved,
            Money lastPaymentBefore,
            Money lastPaymentAfter,
            LocalDate payoffDate) {}

    /**
     * @throws FinancingRuleViolation if the financing is paid off by then, or already has an extra payment that day
     */
    public static RepaymentComparison compute(
            Financing financing, Map<StoredPayment.Key, StoredPayment> stored, Input input) {
        String day = Financing.germanDate(input.date());
        require(
                financing.extraPayments().stream().noneMatch(e -> e.dueDate().equals(input.date())),
                "Am " + day + " ist schon eine Sondertilgung geplant. Bitte ein anderes Datum wählen.");

        FinancingSchedule before = financing.schedule(stored);
        Money net = input.amount().minus(input.saleTax());
        Money wanted = beforeFee(net, input.feePermille());
        require(wanted.isPositive(), "Nach Steuer und Gebühr bleibt nichts zum Tilgen übrig.");
        FinancingSchedule after = financing
                .withExtraPayment(new FinancingExtraPayment(input.date(), wanted))
                .schedule(stored);
        Money repaid = after.rows().stream()
                .filter(r -> r.kind() == PaymentKind.EXTRA && r.dueDate().equals(input.date()))
                .map(FinancingSchedule.Row::payment) // capped at the remaining debt
                .findFirst()
                .orElseThrow(() -> new FinancingRuleViolation(
                        FinancingRuleViolation.Rule.FINANCING_INVALID,
                        "Am " + day + " ist die Finanzierung schon abbezahlt."));
        Money fee = repaid.equals(wanted) ? net.minus(repaid) : permille(repaid, input.feePermille());
        Money leftover = net.minus(repaid).minus(fee);

        LocalDate horizon = before.payoffDate();
        Money keep = keep(input, horizon);
        Money savings = grow(net, input.savingsPermille(), input.date(), horizon);
        Money repay = grow(leftover, input.savingsPermille(), input.date(), horizon)
                .plus(savedPayments(before, after, input, horizon));

        List<Variant> variants = List.of(
                new Variant(Kind.KEEP, keep, Money.ZERO, input.amount()),
                new Variant(Kind.SAVINGS, savings, savings.minus(keep), net),
                new Variant(Kind.REPAY, repay, repay.minus(keep), leftover));
        Kind best = variants.stream()
                .max(Comparator.comparing(Variant::endValue).thenComparing(Variant::available))
                .orElseThrow()
                .kind();
        return new RepaymentComparison(
                horizon,
                variants,
                best,
                new Repayment(
                        repaid,
                        fee,
                        leftover,
                        before.totalInterest().minus(after.totalInterest()),
                        before.rows().getLast().payment(),
                        after.rows().getLast().kind() == PaymentKind.EXTRA
                                ? Money.ZERO
                                : after.rows().getLast().payment(),
                        after.payoffDate()),
                breakEven(input, repay, horizon));
    }

    /** Sold on the horizon: tax on the gains since the start date, plus the tax on the gains before it. */
    private static Money keep(Input input, LocalDate horizon) {
        Money grown = grow(input.amount(), input.returnPermille(), input.date(), horizon);
        Money gain = grown.minus(input.amount());
        Money tax = gain.isPositive() ? permille(gain, input.gainsTaxPermille()) : Money.ZERO;
        return grown.minus(tax).minus(input.saleTax());
    }

    /** Each payment that gets smaller or disappears, with savings interest from its due date to the horizon. */
    private static Money savedPayments(
            FinancingSchedule before, FinancingSchedule after, Input input, LocalDate horizon) {
        NavigableMap<LocalDate, Money> saved = new TreeMap<>();
        for (FinancingSchedule.Row row : before.rows()) {
            if (row.counts()) {
                saved.merge(row.dueDate(), row.payment(), Money::plus);
            }
        }
        for (FinancingSchedule.Row row : after.rows()) {
            boolean theExtraPayment =
                    row.kind() == PaymentKind.EXTRA && row.dueDate().equals(input.date());
            if (row.counts() && !theExtraPayment) {
                saved.merge(row.dueDate(), row.payment().negate(), Money::plus);
            }
        }
        return Money.sum(saved.entrySet().stream()
                .map(e -> grow(e.getValue(), input.savingsPermille(), e.getKey(), horizon))
                .toList());
    }

    /** Solves {@link #keep} = {@code repay} for the return. */
    private static Integer breakEven(Input input, Money repay, LocalDate horizon) {
        double amount = input.amount().cents();
        double needed = repay.plus(input.saleTax()).cents();
        double tax = input.gainsTaxPermille() / 1000.0;
        double growth = needed > amount ? (needed - tax * amount) / (amount * (1 - tax)) : needed / amount;
        double yearly = growth <= 0 ? -1 : Math.expm1(Math.log(growth) / years(input.date(), horizon));
        return yearly < MIN_BREAK_EVEN || yearly > MAX_BREAK_EVEN ? null : (int) Math.round(yearly * 1000);
    }

    /** {@code value × (1 + r)^(days / 365)}, rounded half-up to cents once (ADR-0001 §6). */
    private static Money grow(Money value, int permille, LocalDate from, LocalDate to) {
        if (permille == 0 || value.isZero()) {
            return value;
        }
        // 16 significant digits of a double are enough for cents, as in CompoundInterest.monthlyRate
        double factor = Math.exp(Math.log1p(permille / 1000.0) * years(from, to));
        return round(BigDecimal.valueOf(value.cents())
                .multiply(new BigDecimal(factor, new MathContext(16, RoundingMode.HALF_EVEN))));
    }

    private static double years(LocalDate from, LocalDate to) {
        return ChronoUnit.DAYS.between(from, to) / 365.0;
    }

    /** The largest repayment that leaves room for its fee: {@code net / (1 + fee)}, rounded down. */
    private static Money beforeFee(Money net, int feePermille) {
        return Money.ofCents(BigDecimal.valueOf(net.cents())
                .multiply(THOUSAND)
                .divide(BigDecimal.valueOf(1000L + feePermille), 0, RoundingMode.DOWN)
                .longValueExact());
    }

    private static Money permille(Money value, int permille) {
        return round(BigDecimal.valueOf(value.cents())
                .multiply(BigDecimal.valueOf(permille))
                .divide(THOUSAND));
    }

    private static Money round(BigDecimal cents) {
        return Money.ofCents(cents.setScale(0, RoundingMode.HALF_UP).longValueExact());
    }
}
