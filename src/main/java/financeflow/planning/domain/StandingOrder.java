package financeflow.planning.domain;

import static financeflow.planning.domain.StandingOrderRuleViolation.require;

import financeflow.ledger.domain.Booking;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A stored standing order (ADR-0009 §1): a template that produces ordinary bookings. Only the amount is versioned
 * ({@link #amounts()}); everything else is fixed for the order's life, except name, end date and note.
 *
 * @param toAccountId transfers only
 * @param categoryId income and expenses only
 * @param endDate inclusive, {@code null} if it doesn't end
 * @param bookFrom due dates before it are never booked (ADR-0009 §4)
 * @param bookingError German message of the last failed booking, {@code null} if booking works
 * @param amounts at least one; sorted by {@code validFrom}, the first one valid from the anchor
 */
public record StandingOrder(
        long id,
        String name,
        StandingOrderKind kind,
        long accountId,
        Long toAccountId,
        Long categoryId,
        Interval interval,
        LocalDate anchorDate,
        LocalDate endDate,
        LocalDate bookFrom,
        String note,
        String bookingError,
        List<AmountVersion> amounts) {

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    public StandingOrder {
        amounts = amounts.stream()
                .sorted(Comparator.comparing(AmountVersion::validFrom))
                .toList();
        if (amounts.isEmpty()) {
            throw new IllegalArgumentException("standing order " + id + " has no amount");
        }
    }

    public Schedule schedule() {
        return new Schedule(anchorDate, interval, endDate);
    }

    /** The amount valid on {@code date}: the latest version from before or on it; before the anchor the first one. */
    public Money amountOn(LocalDate date) {
        AmountVersion valid = amounts.getFirst();
        for (AmountVersion version : amounts) {
            if (!version.validFrom().isAfter(date)) {
                valid = version;
            }
        }
        return valid.amount();
    }

    /** The first amount version that starts after {@code date}, as a hint ("ab 01.01.2027: 860,00 €"). */
    public Optional<AmountVersion> nextAmountChangeAfter(LocalDate date) {
        return amounts.stream().filter(v -> v.validFrom().isAfter(date)).findFirst();
    }

    /**
     * The next planned change of the amount after {@code today}: not the first version (the order's start) and none
     * that starts after the end date, as it would never apply.
     */
    public Optional<AmountVersion> plannedChangeAfter(LocalDate today) {
        return amounts.stream()
                .skip(1)
                .filter(v -> v.validFrom().isAfter(today))
                .filter(v -> endDate == null || !v.validFrom().isAfter(endDate))
                .findFirst();
    }

    /** Ended: its last due date can't be today or later. */
    public boolean isEndedOn(LocalDate today) {
        return endDate != null && endDate.isBefore(today);
    }

    /** Whether the generator may book this due date (ADR-0009 §4). */
    public boolean isBookable(LocalDate dueDate) {
        return !dueDate.isBefore(bookFrom);
    }

    /**
     * The order with {@code bookFrom} moved to {@code floor} if that is later (WP-53): while capture is off nothing up
     * to today is booked, and after it is switched on nothing before that day.
     */
    public StandingOrder bookingNotBefore(LocalDate floor) {
        if (!floor.isAfter(bookFrom)) {
            return this;
        }
        return new StandingOrder(
                id,
                name,
                kind,
                accountId,
                toAccountId,
                categoryId,
                interval,
                anchorDate,
                endDate,
                floor,
                note,
                bookingError,
                amounts);
    }

    /**
     * The booking for one due date: an ordinary booking with the due date as date and the amount valid then. The
     * order's name becomes the booking's note, so the transaction list says what it was; the order's note becomes its
     * description.
     */
    public Booking bookingFor(LocalDate dueDate) {
        Money amount = amountOn(dueDate);
        return switch (kind) {
            case INCOME -> Booking.income(dueDate, amount, accountId, categoryId, name, note);
            case EXPENSE -> Booking.expense(dueDate, amount, accountId, categoryId, name, note);
            case TRANSFER -> Booking.transfer(dueDate, amount, accountId, toAccountId, name, note);
        };
    }

    /** Checks a name (required, at most {@link NewStandingOrder#NAME_MAX} chars) and returns it stripped. */
    public static String checkName(String name) {
        String stripped = name == null ? null : name.strip();
        require(stripped != null && !stripped.isEmpty(), "Der Name fehlt.");
        require(
                stripped.length() <= NewStandingOrder.NAME_MAX,
                "Der Name ist länger als " + NewStandingOrder.NAME_MAX + " Zeichen.");
        return stripped;
    }

    /** Checks a new end date and note. */
    public static void checkDetails(LocalDate anchorDate, LocalDate endDate, String note) {
        checkEndDate(anchorDate, endDate);
        String normalized = normalizeNote(note);
        require(
                normalized == null || normalized.length() <= NewStandingOrder.NOTE_MAX,
                "Die Notiz ist länger als " + NewStandingOrder.NOTE_MAX + " Zeichen.");
    }

    static void checkEndDate(LocalDate anchorDate, LocalDate endDate) {
        require(
                endDate == null || !endDate.isBefore(anchorDate),
                "Die letzte Ausführung liegt vor der ersten (" + GERMAN_DATE.format(anchorDate) + ").");
    }

    /** Blank = no note; otherwise stripped. */
    public static String normalizeNote(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    static String germanDate(LocalDate date) {
        return GERMAN_DATE.format(date);
    }
}
