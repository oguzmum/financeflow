package financeflow.planning.domain;

import financeflow.ledger.domain.Booking;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A stored financing (ADR-0010 §1): the contract figures from which the schedule is computed. Account, category,
 * principal and dates are fixed for its life; terms versions, extra payments, balance checks, name and note can change.
 *
 * @param lastDueDate last regular payment (balloon / end of term), {@code null} = until paid off
 * @param bookFrom due dates before it are never booked (ADR-0009 §4)
 * @param bookingError German message of the last failed booking, {@code null} if booking works
 * @param terms at least one, sorted by {@code validFrom}; the first one valid from {@code firstDueDate}
 * @param extraPayments sorted by date
 * @param balanceChecks sorted by date
 */
public record Financing(
        long id,
        String name,
        long accountId,
        long categoryId,
        Money principal,
        LocalDate firstDueDate,
        LocalDate lastDueDate,
        LocalDate bookFrom,
        String note,
        String bookingError,
        List<FinancingTerms> terms,
        List<FinancingExtraPayment> extraPayments,
        List<BalanceCheck> balanceChecks) {

    public static final int NAME_MAX = 60;
    public static final int NOTE_MAX = 200;

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    public Financing {
        terms = terms.stream()
                .sorted(Comparator.comparing(FinancingTerms::validFrom))
                .toList();
        extraPayments = extraPayments.stream()
                .sorted(Comparator.comparing(FinancingExtraPayment::dueDate))
                .toList();
        balanceChecks = balanceChecks.stream()
                .sorted(Comparator.comparing(BalanceCheck::date))
                .toList();
        if (terms.isEmpty()) {
            throw new IllegalArgumentException("financing " + id + " has no terms");
        }
    }

    /**
     * A one-off payment (Einmalzahlung): no monthly rate, the whole amount is due once, on {@code firstDueDate} =
     * {@code lastDueDate}.
     */
    public boolean isOneOff() {
        return terms.getFirst().installment().isZero();
    }

    /** Payment number {@code n} (0 = the first), always from the anchor; a missing day is the month's last day. */
    public LocalDate dueDate(long n) {
        return firstDueDate.plusMonths(n);
    }

    /** Whether {@code date} is a regular due date (ignoring when the financing is paid off). */
    public boolean isDueDate(LocalDate date) {
        if (date.isBefore(firstDueDate)) {
            return false;
        }
        long months = ChronoUnit.MONTHS.between(firstDueDate, date);
        for (long n = Math.max(0, months - 1); n <= months + 1; n++) {
            if (dueDate(n).equals(date)) {
                return true;
            }
        }
        return false;
    }

    /** The terms valid on {@code date}: the latest version from before or on it; before the start the first one. */
    public FinancingTerms termsOn(LocalDate date) {
        FinancingTerms valid = terms.getFirst();
        for (FinancingTerms version : terms) {
            if (!version.validFrom().isAfter(date)) {
                valid = version;
            }
        }
        return valid;
    }

    /** The first assumed terms version (the follow-up rate after the fixed-rate period), if any. */
    public Optional<FinancingTerms> firstAssumed() {
        return terms.stream().filter(FinancingTerms::assumed).findFirst();
    }

    /** Whether the generator may book this due date (ADR-0009 §4). */
    public boolean isBookable(LocalDate dueDate) {
        return !dueDate.isBefore(bookFrom);
    }

    /**
     * The financing with {@code bookFrom} moved to {@code floor} if that is later (WP-53), like
     * {@link StandingOrder#bookingNotBefore}. The schedule's figures don't depend on it, only the payments' status.
     */
    public Financing bookingNotBefore(LocalDate floor) {
        if (!floor.isAfter(bookFrom)) {
            return this;
        }
        return new Financing(
                id,
                name,
                accountId,
                categoryId,
                principal,
                firstDueDate,
                lastDueDate,
                floor,
                note,
                bookingError,
                terms,
                extraPayments,
                balanceChecks);
    }

    /** The financing with these extra payments instead of its own, for a what-if calculation; nothing is stored. */
    public Financing withExtraPayments(List<FinancingExtraPayment> extras) {
        return new Financing(
                id,
                name,
                accountId,
                categoryId,
                principal,
                firstDueDate,
                lastDueDate,
                bookFrom,
                note,
                bookingError,
                terms,
                extras,
                balanceChecks);
    }

    /** Without the future extra payments of its repayment plan (ADR-0015): what it would be without the plan. */
    public Financing withoutPlanAfter(LocalDate today) {
        return withExtraPayments(extraPayments.stream()
                .filter(e -> !e.fromPlan() || !e.dueDate().isAfter(today))
                .toList());
    }

    /** The schedule, computed from the contract figures and the stored payments (ADR-0010 §2). */
    public FinancingSchedule schedule(Map<StoredPayment.Key, StoredPayment> stored) {
        return FinancingSchedule.compute(this, stored);
    }

    /**
     * The ordinary expense booking of one payment: due date, computed amount, the financing's account and category.
     * The name (plus "Sondertilgung" for an extra payment) becomes the booking's note, the financing's note its
     * description.
     */
    public Booking bookingFor(FinancingSchedule.Row row) {
        String text = row.kind() == PaymentKind.EXTRA ? name + " · Sondertilgung" : name;
        return Booking.expense(row.dueDate(), row.payment(), accountId, categoryId, text, note);
    }

    /** Blank = no note; otherwise stripped. */
    public static String normalizeNote(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    /** Checks a name and note (the only fields of the financing itself that can change). */
    public static String checkName(String name) {
        String stripped = name == null ? null : name.strip();
        FinancingRuleViolation.require(stripped != null && !stripped.isEmpty(), "Der Name fehlt.");
        FinancingRuleViolation.require(
                stripped.length() <= NAME_MAX, "Der Name ist länger als " + NAME_MAX + " Zeichen.");
        return stripped;
    }

    public static String checkNote(String note) {
        String normalized = normalizeNote(note);
        FinancingRuleViolation.require(
                normalized == null || normalized.length() <= NOTE_MAX,
                "Die Notiz ist länger als " + NOTE_MAX + " Zeichen.");
        return normalized;
    }

    static String germanDate(LocalDate date) {
        return GERMAN_DATE.format(date);
    }
}
