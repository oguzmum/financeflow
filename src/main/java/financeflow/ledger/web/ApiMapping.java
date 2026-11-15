package financeflow.ledger.web;

import financeflow.ledger.BookingView;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.Booking;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.CorrectionDirection;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Locale;

/** Ledger types ↔ generated API models. Enum values map by name (API: lower-case, Java: upper-case). */
final class ApiMapping {

    /** "Today" for default dates and balances: the user's time zone, not the server's (which runs on UTC). */
    static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private ApiMapping() {}

    static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    static <E extends Enum<E>> E toDomain(Enum<?> api, Class<E> type) {
        return api == null ? null : Enum.valueOf(type, api.name());
    }

    static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    static Booking toApi(BookingView b) {
        Booking booking = new Booking(
                b.id(),
                BookingKind.fromValue(lower(b.kind())),
                b.date(),
                b.amount().cents(),
                new AccountRef(b.accountId(), b.accountName()));
        if (b.toAccountId() != null) {
            booking.toAccount(new AccountRef(b.toAccountId(), b.toAccountName()));
        }
        if (b.categoryId() != null) {
            booking.category(new CategoryRef(b.categoryId(), b.mainCategory()).subcategory(b.subcategory()));
        }
        if (b.direction() != null) {
            booking.direction(CorrectionDirection.fromValue(lower(b.direction())));
        }
        return booking.note(b.note()).description(b.description());
    }

    /** Blank optional text counts as absent (er-mvp.md conventions). */
    static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
