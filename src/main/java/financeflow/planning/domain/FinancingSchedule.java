package financeflow.planning.domain;

import financeflow.shared.Money;
import financeflow.shared.MoneyFormat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The computed schedule of a financing (ADR-0010 §2); nothing of it is stored. Payment <i>n</i> is due on
 * {@code firstDueDate} + <i>n</i> months. For each due date, in order:
 *
 * <ol>
 *   <li>The latest balance check with a date ≤ the due date resets the remaining debt.
 *   <li>Interest = remaining × rate / 100 / 12, rounded half-up to cents once per period (ADR-0001).
 *   <li>Payment = the installment of the terms valid on the due date; the last payment (remaining + interest ≤
 *       installment, or the due date is {@code lastDueDate} or later) pays remaining + interest. Then it's paid off.
 *   <li>Principal part = payment − interest. An installment that doesn't cover the interest is rejected.
 *   <li>Extra payments reduce the remaining debt on their date (capped at the remaining debt), after the installment of
 *       the same date. The installment stays, so the term gets shorter.
 *   <li>A skipped payment doesn't reduce the remaining debt; the interest is still charged (added to it).
 * </ol>
 *
 * @param rows every payment, oldest first; the last one leaves 0
 * @param points the remaining debt after each event (payments and balance checks), oldest first
 * @param computedAtChecks per balance check: what the schedule had computed just before the bank's value replaced it
 */
public record FinancingSchedule(
        Money principal, List<Row> rows, List<Point> points, Map<LocalDate, Money> computedAtChecks) {

    /** No financing runs longer than 100 years; beyond that the figures can't be right. */
    public static final int MAX_PAYMENTS = 1200;

    private static final BigDecimal MONTHS_TIMES_PERCENT = BigDecimal.valueOf(1200);

    /**
     * One payment.
     *
     * @param payment the amount paid (for a skipped one: the amount that would have been paid)
     * @param principal the principal part; negative for a skipped installment (its interest adds to the debt)
     * @param remaining the remaining debt after it
     * @param assumed paid under assumed terms (follow-up rate after the fixed-rate period)
     * @param last the payment that pays the financing off
     * @param balloon {@code last} and due on {@code lastDueDate}: the balloon payment (Schlussrate)
     * @param bookingId set iff booked
     */
    public record Row(
            LocalDate dueDate,
            PaymentKind kind,
            Money payment,
            Money interest,
            Money principal,
            Money remaining,
            boolean assumed,
            boolean last,
            boolean balloon,
            OccurrenceStatus status,
            Long bookingId) {

        /** Whether it counts as money leaving the account (everything except skipped ones). */
        public boolean counts() {
            return status != OccurrenceStatus.SKIPPED;
        }
    }

    /** The remaining debt after an event on {@code date}. */
    public record Point(LocalDate date, Money remaining) {}

    /**
     * Computes the schedule.
     *
     * @param stored the financing's stored payments (booked or skipped)
     * @throws FinancingRuleViolation if an installment doesn't cover the interest, or it would run over 100 years
     */
    public static FinancingSchedule compute(Financing f, Map<StoredPayment.Key, StoredPayment> stored) {
        List<Row> rows = new ArrayList<>();
        List<Point> points = new ArrayList<>();
        Map<LocalDate, Money> computed = new LinkedHashMap<>();
        Deque<BalanceCheck> checks = new ArrayDeque<>(f.balanceChecks());
        Deque<FinancingExtraPayment> extras = new ArrayDeque<>(f.extraPayments());
        Money remaining = f.principal();

        for (int n = 0; ; n++) {
            if (n >= MAX_PAYMENTS) {
                throw new FinancingRuleViolation(
                        FinancingRuleViolation.Rule.INSTALLMENT_TOO_LOW,
                        "Mit dieser Rate wäre „" + f.name() + "“ nach 100 Jahren noch nicht abbezahlt.");
            }
            LocalDate due = f.dueDate(n);

            // Checks up to the due date and extra payments before it, by date (a check first on the same date)
            while (true) {
                BalanceCheck check = checks.peek();
                FinancingExtraPayment extra = extras.peek();
                boolean checkDue = check != null && !check.date().isAfter(due);
                boolean extraDue = extra != null && extra.dueDate().isBefore(due);
                if (checkDue && (!extraDue || !check.date().isAfter(extra.dueDate()))) {
                    checks.poll();
                    computed.put(check.date(), remaining);
                    remaining = check.remaining();
                    points.add(new Point(check.date(), remaining));
                } else if (extraDue) {
                    extras.poll();
                    if (remaining.isPositive()) {
                        remaining = extra(f, extra, remaining, stored, rows, points);
                    }
                } else {
                    break;
                }
            }
            if (!remaining.isPositive()) {
                break; // paid off by an extra payment or a check of 0
            }

            FinancingTerms terms = f.termsOn(due);
            Money interest = interest(remaining, terms.interestRate());
            StoredPayment row = stored.get(new StoredPayment.Key(due, PaymentKind.INSTALLMENT));
            OccurrenceStatus status = status(f, due, row);
            boolean atEnd = f.lastDueDate() != null && !due.isBefore(f.lastDueDate());
            Money owed = remaining.plus(interest);
            boolean last = atEnd || owed.compareTo(terms.installment()) <= 0;
            Money payment = last ? owed : terms.installment();

            if (status == OccurrenceStatus.SKIPPED) {
                remaining = owed; // the interest is still charged
                rows.add(new Row(
                        due,
                        PaymentKind.INSTALLMENT,
                        payment,
                        interest,
                        interest.negate(),
                        remaining,
                        terms.assumed(),
                        false,
                        false,
                        status,
                        null));
                points.add(new Point(due, remaining));
            } else {
                if (!last && terms.installment().compareTo(interest) <= 0) {
                    throw new FinancingRuleViolation(
                            FinancingRuleViolation.Rule.INSTALLMENT_TOO_LOW,
                            "Rate deckt die Zinsen nicht: am " + Financing.germanDate(due) + " sind "
                                    + MoneyFormat.format(interest) + " Zinsen fällig, die Rate ist "
                                    + MoneyFormat.format(terms.installment()) + ".");
                }
                Money principalPart = payment.minus(interest);
                remaining = remaining.minus(principalPart);
                rows.add(new Row(
                        due,
                        PaymentKind.INSTALLMENT,
                        payment,
                        interest,
                        principalPart,
                        remaining,
                        terms.assumed(),
                        last,
                        last && atEnd,
                        status,
                        row == null ? null : row.bookingId()));
                points.add(new Point(due, remaining));
                if (last) {
                    break;
                }
            }

            // Extra payments on the due date itself come after the installment
            while (!extras.isEmpty() && extras.peek().dueDate().equals(due)) {
                FinancingExtraPayment extra = extras.poll();
                if (remaining.isPositive()) {
                    remaining = extra(f, extra, remaining, stored, rows, points);
                }
            }
            if (!remaining.isPositive()) {
                break;
            }
        }
        return new FinancingSchedule(f.principal(), List.copyOf(rows), List.copyOf(points), computed);
    }

    private static Money extra(
            Financing f,
            FinancingExtraPayment extra,
            Money remaining,
            Map<StoredPayment.Key, StoredPayment> stored,
            List<Row> rows,
            List<Point> points) {
        Money amount = extra.amount().compareTo(remaining) > 0 ? remaining : extra.amount();
        StoredPayment row = stored.get(new StoredPayment.Key(extra.dueDate(), PaymentKind.EXTRA));
        OccurrenceStatus status = status(f, extra.dueDate(), row);
        Money after = status == OccurrenceStatus.SKIPPED ? remaining : remaining.minus(amount);
        boolean paidOff = !after.isPositive();
        rows.add(new Row(
                extra.dueDate(),
                PaymentKind.EXTRA,
                amount,
                Money.ZERO,
                status == OccurrenceStatus.SKIPPED ? Money.ZERO : amount,
                after,
                false,
                paidOff,
                false,
                status,
                row == null ? null : row.bookingId()));
        points.add(new Point(extra.dueDate(), after));
        return after;
    }

    private static OccurrenceStatus status(Financing f, LocalDate dueDate, StoredPayment row) {
        if (row != null) {
            return row.status();
        }
        return f.isBookable(dueDate) ? OccurrenceStatus.PLANNED : OccurrenceStatus.NOT_BOOKED;
    }

    /** remaining × rate / 100 / 12, in decimal, rounded half-up to the cent (ADR-0001 §6). */
    public static Money interest(Money remaining, BigDecimal ratePercent) {
        if (ratePercent.signum() == 0 || !remaining.isPositive()) {
            return Money.ZERO;
        }
        return Money.ofCents(BigDecimal.valueOf(remaining.cents())
                .multiply(ratePercent)
                .divide(MONTHS_TIMES_PERCENT, 0, RoundingMode.HALF_UP)
                .longValueExact());
    }

    // --- derived figures ---------------------------------------------------------------------------------------------

    /** The remaining debt at the end of {@code date}: after every payment and check up to it. */
    public Money remainingOn(LocalDate date) {
        Money result = principal;
        for (Point point : points) {
            if (point.date().isAfter(date)) {
                break;
            }
            result = point.remaining();
        }
        return result;
    }

    /** The date of the payment that pays it off. */
    public LocalDate payoffDate() {
        return rows.isEmpty()
                ? points.isEmpty() ? null : points.getLast().date()
                : rows.getLast().dueDate();
    }

    /** Whether it is paid off at the end of {@code date}. */
    public boolean isPaidOffOn(LocalDate date) {
        LocalDate payoff = payoffDate();
        return payoff != null && !payoff.isAfter(date);
    }

    /** Interest over the whole term, skipped payments' interest included. */
    public Money totalInterest() {
        return Money.sum(rows.stream().map(Row::interest).toList());
    }

    /** Whether any payment uses assumed terms. */
    public boolean hasAssumption() {
        return rows.stream().anyMatch(Row::assumed);
    }

    /** The first payment after {@code date} that isn't skipped. */
    public Optional<Row> nextAfter(LocalDate date) {
        return rows.stream()
                .filter(r -> r.dueDate().isAfter(date) && r.counts())
                .findFirst();
    }

    /** The last payment, if it is a balloon payment (Schlussrate). */
    public Optional<Row> balloon() {
        return rows.isEmpty() || !rows.getLast().balloon() ? Optional.empty() : Optional.of(rows.getLast());
    }

    /** Regular payments (installments) after {@code date} that aren't skipped. */
    public int installmentsAfter(LocalDate date) {
        return (int) rows.stream()
                .filter(r -> r.kind() == PaymentKind.INSTALLMENT && r.dueDate().isAfter(date) && r.counts())
                .count();
    }

    /** Every payment in {@code [from, to]}. */
    public List<Row> between(LocalDate from, LocalDate to) {
        return rows.stream()
                .filter(r -> !r.dueDate().isBefore(from) && !r.dueDate().isAfter(to))
                .toList();
    }
}
