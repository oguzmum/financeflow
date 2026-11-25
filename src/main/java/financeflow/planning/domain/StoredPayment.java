package financeflow.planning.domain;

import java.time.LocalDate;

/**
 * A row of {@code financing_occurrence}: a payment that was booked or skipped. A payment without a row is still open.
 *
 * @param bookingId set iff booked
 */
public record StoredPayment(
        long financingId, LocalDate dueDate, PaymentKind kind, OccurrenceStatus status, Long bookingId) {

    public StoredPayment {
        if (status != OccurrenceStatus.BOOKED && status != OccurrenceStatus.SKIPPED) {
            throw new IllegalArgumentException("stored payments are booked or skipped, not " + status);
        }
        if ((status == OccurrenceStatus.BOOKED) != (bookingId != null)) {
            throw new IllegalArgumentException("a booked payment has a booking, a skipped one hasn't");
        }
    }

    /** Key of a payment within one financing. */
    public record Key(LocalDate dueDate, PaymentKind kind) {}

    public Key key() {
        return new Key(dueDate, kind);
    }
}
