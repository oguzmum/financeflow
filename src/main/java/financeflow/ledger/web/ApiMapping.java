package financeflow.ledger.web;

import financeflow.ledger.BookingView;
import financeflow.ledger.RestructureGuard;
import financeflow.ledger.RestructurePreview;
import financeflow.shared.Money;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.Booking;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.CategoryRef;
import generated.financeflow.api.model.CorrectionDirection;
import generated.financeflow.api.model.CostType;
import generated.financeflow.api.model.CostTypeChange;
import generated.financeflow.api.model.RestructureBookings;
import generated.financeflow.api.model.RestructureCategory;
import generated.financeflow.api.model.RestructureSubcategory;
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

    /** Merge, move and re-assign preview (WP-45). */
    static generated.financeflow.api.model.RestructurePreview toApi(RestructurePreview p) {
        var bookings = new RestructureBookings(
                        p.bookings().count(), p.bookings().sum().cents())
                .first(p.bookings().first())
                .last(p.bookings().last());
        var preview = new generated.financeflow.api.model.RestructurePreview()
                .source(new RestructureCategory(p.source().id(), p.source().name()))
                .target(new RestructureCategory(p.target().id(), p.target().name()))
                .bookings(bookings)
                .standingOrders(p.standingOrders())
                .financings(p.financings())
                .subcategories(p.subcategories().stream()
                        .map(s -> new RestructureSubcategory(s.name(), s.targetName(), s.merged()))
                        .toList())
                .shiftingMains(p.shiftingMains())
                .sourceDeleted(p.sourceDeleted());
        if (p.costTypeChange() != null) {
            preview.costTypeChange(new CostTypeChange(
                    p.costTypeChange().bookings(),
                    CostType.fromValue(lower(p.costTypeChange().from())),
                    CostType.fromValue(lower(p.costTypeChange().to()))));
        }
        return preview;
    }

    /** {@code null} when the client sent no guard. */
    static RestructureGuard toDomain(generated.financeflow.api.model.RestructureGuard g) {
        return g == null
                ? null
                : new RestructureGuard(
                        g.getBookingCount(),
                        Money.ofCents(g.getBookingSum()),
                        g.getStandingOrders(),
                        g.getFinancings());
    }

    /** Blank optional text counts as absent (er-mvp.md conventions). */
    static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
