package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Map;

/**
 * One due date of a standing order with its amount and status. The shared base of overview and projection (ADR-0009
 * §6).
 *
 * @param amount valid on the due date
 * @param bookingId set iff booked
 */
public record Occurrence(
        long standingOrderId, LocalDate dueDate, Money amount, OccurrenceStatus status, Long bookingId) {

    /**
     * The occurrence of {@code order} on {@code dueDate}, given the stored rows of that order.
     *
     * @param stored the order's stored occurrences by due date
     */
    public static Occurrence of(StandingOrder order, LocalDate dueDate, Map<LocalDate, StoredOccurrence> stored) {
        StoredOccurrence row = stored.get(dueDate);
        OccurrenceStatus status;
        if (row != null) {
            status = row.status();
        } else if (order.isBookable(dueDate)) {
            status = OccurrenceStatus.PLANNED;
        } else {
            status = OccurrenceStatus.NOT_BOOKED;
        }
        return new Occurrence(
                order.id(), dueDate, order.amountOn(dueDate), status, row == null ? null : row.bookingId());
    }

    /** Whether it counts in sums: everything except skipped ones (ADR-0009 §5, §6). */
    public boolean counts() {
        return status != OccurrenceStatus.SKIPPED;
    }
}
