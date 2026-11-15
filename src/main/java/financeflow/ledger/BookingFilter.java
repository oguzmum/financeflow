package financeflow.ledger;

import financeflow.ledger.domain.BookingKind;
import java.time.LocalDate;

/**
 * Filters of the transaction list (FR-TX-4); {@code null} means "any". All combine with AND.
 *
 * @param accountId matches both sides of a transfer
 * @param categoryId a main category includes its subcategories
 * @param text case-insensitive, in note, description and category/subcategory names
 */
public record BookingFilter(
        LocalDate from, LocalDate to, Long accountId, Long categoryId, BookingKind kind, String text) {

    public static final BookingFilter NONE = new BookingFilter(null, null, null, null, null, null);
}
