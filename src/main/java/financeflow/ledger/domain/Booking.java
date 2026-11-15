package financeflow.ledger.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The content of one booking (ADR-0002): income, expense, transfer or balance correction. Immutable; create it with
 * the factory methods, which only take the fields that make sense for each kind.
 *
 * <p>The constructor checks every single-row rule (B1-B4, B6 in er-mvp.md) the database also enforces, so invalid
 * input fails with a clear message before any SQL runs. Rules that need other rows (accounts, categories, balances)
 * are checked by {@code BookingService}.
 *
 * <p>Blank note/description are stored as {@code null} ("no value" is always {@code null}, er-mvp.md conventions).
 */
public record Booking(
        BookingKind kind,
        LocalDate date,
        Money amount,
        long accountId,
        Long toAccountId,
        Long categoryId,
        CorrectionDirection direction,
        String note,
        String description) {

    public static final int NOTE_MAX = 200;
    public static final int DESCRIPTION_MAX = 2000;

    public Booking {
        note = blankToNull(note);
        description = blankToNull(description);

        require(kind != null, "Die Buchungsart fehlt.");
        require(date != null, "Das Datum fehlt.");
        require(amount != null && amount.isPositive(), "Der Betrag muss größer als 0 sein.");
        require(
                (kind == BookingKind.TRANSFER) == (toAccountId != null),
                "Nur eine Umbuchung hat ein Zielkonto, und sie braucht eins.");
        require(toAccountId == null || toAccountId != accountId, "Eine Umbuchung braucht zwei verschiedene Konten.");
        require(
                (kind == BookingKind.INCOME || kind == BookingKind.EXPENSE) == (categoryId != null),
                "Nur Einnahmen und Ausgaben haben eine Kategorie, und sie brauchen eine.");
        require(
                (kind == BookingKind.CORRECTION) == (direction != null),
                "Nur eine Korrektur hat eine Richtung, und sie braucht eine.");
        require(note == null || note.length() <= NOTE_MAX, "Die Notiz ist länger als " + NOTE_MAX + " Zeichen.");
        require(
                description == null || description.length() <= DESCRIPTION_MAX,
                "Die Beschreibung ist länger als " + DESCRIPTION_MAX + " Zeichen.");
    }

    public static Booking income(
            LocalDate date, Money amount, long accountId, long categoryId, String note, String description) {
        return new Booking(BookingKind.INCOME, date, amount, accountId, null, categoryId, null, note, description);
    }

    public static Booking expense(
            LocalDate date, Money amount, long accountId, long categoryId, String note, String description) {
        return new Booking(BookingKind.EXPENSE, date, amount, accountId, null, categoryId, null, note, description);
    }

    public static Booking transfer(
            LocalDate date, Money amount, long fromAccountId, long toAccountId, String note, String description) {
        return new Booking(
                BookingKind.TRANSFER, date, amount, fromAccountId, toAccountId, null, null, note, description);
    }

    public static Booking correction(
            LocalDate date,
            Money amount,
            long accountId,
            CorrectionDirection direction,
            String note,
            String description) {
        return new Booking(BookingKind.CORRECTION, date, amount, accountId, null, null, direction, note, description);
    }

    /** The accounts whose balance this booking changes: the account, plus the target for a transfer. */
    public Set<Long> accountIds() {
        return Stream.of(accountId, toAccountId).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new LedgerRuleViolation(LedgerRuleViolation.Rule.BOOKING_INVALID, message);
        }
    }
}
