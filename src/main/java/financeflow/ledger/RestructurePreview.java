package financeflow.ledger;

import financeflow.ledger.domain.BookingStats;
import financeflow.ledger.domain.CostType;
import java.util.List;

/**
 * What a category merge, move or re-assignment does (WP-45). The dry run and the real call return the same preview,
 * computed by the same code. History follows the current tree (ADR-0004, SCD type 1): the grand total per year and
 * kind never changes, main-category and fixed/variable subtotals may shift, and the preview names them.
 *
 * @param bookings the bookings that change their category or main category
 * @param standingOrders standing orders re-pointed (merge) or following the category (move)
 * @param financings financings re-pointed (merge) or following the category (move)
 * @param subcategories main → main merge only: what happens to each subcategory of the source
 * @param costTypeChange {@code null} when no booking changes its cost type
 * @param shiftingMains names of the main categories whose totals change
 * @param sourceDeleted the source is deleted afterwards (merge)
 */
public record RestructurePreview(
        Named source,
        Named target,
        BookingStats bookings,
        int standingOrders,
        int financings,
        List<SubcategoryChange> subcategories,
        CostTypeChange costTypeChange,
        List<String> shiftingMains,
        boolean sourceDeleted) {

    public record Named(long id, String name) {}

    /** @param merged {@code true}: merged into the target's subcategory {@code targetName}; else moved under the target */
    public record SubcategoryChange(String name, String targetName, boolean merged) {}

    /** @param bookings how many bookings switch from {@code from} to {@code to} */
    public record CostTypeChange(int bookings, CostType from, CostType to) {}

    /** Whether the preview still matches what the client confirmed. */
    public boolean matches(RestructureGuard expected) {
        return expected.bookingCount() == bookings.count()
                && expected.bookingSum().equals(bookings.sum())
                && expected.standingOrders() == standingOrders
                && expected.financings() == financings;
    }
}
