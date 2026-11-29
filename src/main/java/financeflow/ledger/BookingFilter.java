package financeflow.ledger;

import financeflow.ledger.domain.BookingKind;
import java.time.LocalDate;

/**
 * Filters of the transaction list (FR-TX-4); {@code null} means "any". All combine with AND.
 *
 * @param accountId matches both sides of a transfer
 * @param categoryId a main category includes its subcategories, unless {@code exactCategory}
 * @param kind the booking kind
 * @param text case-insensitive, in note, description and category/subcategory names
 * @param exactCategory only the bookings on {@code categoryId} itself, not on its subcategories (WP-45 re-assign)
 */
public record BookingFilter(
        LocalDate from,
        LocalDate to,
        Long accountId,
        Long categoryId,
        BookingKind kind,
        String text,
        boolean exactCategory) {

    public static final BookingFilter NONE = new BookingFilter(null, null, null, null, null, null, false);
}
