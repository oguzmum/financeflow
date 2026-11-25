package financeflow.planning.domain;

import java.time.LocalDate;

/**
 * A row of {@code standing_order_occurrence}: a due date that was booked or skipped. A due date without a row is still
 * open.
 *
 * @param status {@link OccurrenceStatus#BOOKED} or {@link OccurrenceStatus#SKIPPED}
 * @param bookingId set iff booked
 */
public record StoredOccurrence(long standingOrderId, LocalDate dueDate, OccurrenceStatus status, Long bookingId) {

    public StoredOccurrence {
        if (status != OccurrenceStatus.BOOKED && status != OccurrenceStatus.SKIPPED) {
            throw new IllegalArgumentException("stored occurrences are booked or skipped, not " + status);
        }
        if ((status == OccurrenceStatus.BOOKED) != (bookingId != null)) {
            throw new IllegalArgumentException("a booked occurrence has a booking, a skipped one hasn't");
        }
    }
}
