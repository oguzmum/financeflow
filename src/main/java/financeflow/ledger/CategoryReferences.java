package financeflow.ledger;

import java.util.Collection;

/**
 * Outbound port for everything outside the ledger that points at a category (WP-45): standing orders, financings and
 * the wishlist's planned category live in {@code planning}, which implements this port. The ledger doesn't know
 * {@code planning} (ADR-0005): a merge calls {@link #repoint} inside its own transaction, so either everything moves
 * or nothing does.
 */
public interface CategoryReferences {

    /** How many templates book on any of these categories. */
    Usage usage(Collection<Long> categoryIds);

    /** Every reference to {@code fromCategoryId} now points to {@code toCategoryId} (same kind, checked by the ledger). */
    void repoint(long fromCategoryId, long toCategoryId);

    /** References that block deleting a category and that a merge re-points. */
    record Usage(int standingOrders, int financings) {

        public static final Usage NONE = new Usage(0, 0);

        public Usage plus(Usage other) {
            return new Usage(standingOrders + other.standingOrders, financings + other.financings);
        }

        public boolean isEmpty() {
            return standingOrders == 0 && financings == 0;
        }
    }
}
