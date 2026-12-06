package financeflow.ledger.web;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_INVALID;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_NOT_FOUND;
import static financeflow.ledger.web.ApiMapping.toDomain;

import financeflow.ledger.BookingFilter;
import financeflow.ledger.BookingService;
import financeflow.ledger.BookingSlice;
import financeflow.ledger.BookingView;
import financeflow.ledger.CaptureSettings;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.shared.Money;
import generated.financeflow.api.BookingsApi;
import generated.financeflow.api.model.BookingInput;
import generated.financeflow.api.model.BookingKind;
import generated.financeflow.api.model.BookingPage;
import generated.financeflow.api.model.BookingReassign;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Bookings (WP-26): capture, edit, delete, transaction list. Capture, edit and delete only while capture is on (WP-53). */
@RestController
@RequestMapping("/api")
class BookingsController implements BookingsApi {

    private final BookingService bookings;
    private final LedgerQueries queries;
    private final CaptureSettings capture;

    BookingsController(BookingService bookings, LedgerQueries queries, CaptureSettings capture) {
        this.bookings = bookings;
        this.queries = queries;
        this.capture = capture;
    }

    @Override
    public BookingPage listBookings(
            LocalDate from,
            LocalDate to,
            Long accountId,
            Long categoryId,
            Boolean exactCategory,
            BookingKind kind,
            String q,
            Integer limit,
            String cursor) {
        BookingFilter filter = new BookingFilter(
                from,
                to,
                accountId,
                categoryId,
                toDomain(kind, financeflow.ledger.domain.BookingKind.class),
                ApiMapping.trimToNull(q),
                Boolean.TRUE.equals(exactCategory));
        BookingSlice slice = queries.bookings(filter, decode(cursor), limit);
        BookingPage page =
                new BookingPage(slice.items().stream().map(ApiMapping::toApi).toList());
        if (slice.next() != null) {
            page.nextCursor(encode(slice.next()));
        }
        return page;
    }

    /** Split tool (WP-45): one source category, one target, all or nothing. */
    @Override
    public generated.financeflow.api.model.RestructurePreview reassignBookingCategory(BookingReassign body) {
        return ApiMapping.toApi(
                bookings.reassignCategory(body.getBookingIds(), body.getTargetCategoryId(), body.getDryRun()));
    }

    /** Corrections are created through {@code POST /accounts/{id}/balance-corrections} only. */
    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.Booking createBooking(UUID key, BookingInput body) {
        capture.requireEnabled();
        if (body.getKind() == BookingKind.CORRECTION) {
            throw new LedgerRuleViolation(
                    BOOKING_INVALID, "Korrekturen entstehen nur über die Saldokorrektur eines Kontos.");
        }
        long id = bookings.create(toBooking(body), key);
        return view(id);
    }

    @Override
    public generated.financeflow.api.model.Booking getBooking(Long bookingId) {
        return view(bookingId);
    }

    /** Whole content; an income/expense/transfer can't become a correction. */
    @Override
    public generated.financeflow.api.model.Booking updateBooking(Long bookingId, BookingInput body) {
        capture.requireEnabled();
        BookingView existing = load(bookingId);
        if (body.getKind() == BookingKind.CORRECTION
                && existing.kind() != financeflow.ledger.domain.BookingKind.CORRECTION) {
            throw new LedgerRuleViolation(
                    BOOKING_INVALID, "Eine Buchung lässt sich nicht in eine Korrektur umwandeln.");
        }
        bookings.edit(bookingId, toBooking(body));
        return view(bookingId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteBooking(Long bookingId) {
        capture.requireEnabled();
        bookings.delete(bookingId);
    }

    private generated.financeflow.api.model.Booking view(long bookingId) {
        return ApiMapping.toApi(load(bookingId));
    }

    private BookingView load(long bookingId) {
        return queries.booking(bookingId)
                .orElseThrow(() -> new LedgerRuleViolation(
                        BOOKING_NOT_FOUND, "Die Buchung " + bookingId + " gibt es nicht (mehr)."));
    }

    /** The ledger's constructor checks which fields belong to which kind (ADR-0002, {@code BOOKING_INVALID}). */
    private static Booking toBooking(BookingInput b) {
        return new Booking(
                toDomain(b.getKind(), financeflow.ledger.domain.BookingKind.class),
                b.getDate(),
                Money.ofCents(b.getAmount()),
                b.getAccountId(),
                b.getToAccountId(),
                b.getCategoryId(),
                toDomain(b.getDirection(), financeflow.ledger.domain.CorrectionDirection.class),
                ApiMapping.trimToNull(b.getNote()),
                ApiMapping.trimToNull(b.getDescription()));
    }

    // --- cursor: opaque to the client, "date:id" in base64url ---------------------------------------------------

    private static String encode(BookingSlice.Position position) {
        String plain = position.date() + ":" + position.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    private static BookingSlice.Position decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String plain = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int colon = plain.indexOf(':');
            return new BookingSlice.Position(
                    LocalDate.parse(plain.substring(0, colon)), Long.parseLong(plain.substring(colon + 1)));
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid cursor", e);
        }
    }
}
