package financeflow.ledger.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/** Port for storing bookings and reading what the booking rules need. Implemented with jOOQ in the adapter. */
public interface BookingRepository {

    Optional<StoredBooking> find(long id);

    Optional<StoredBooking> findByCaptureKey(UUID captureKey);

    /**
     * Inserts the booking.
     *
     * @param captureKey idempotency key (QA-12), or {@code null}
     * @return the new id, or empty if a booking with this capture key already exists (insert skipped, no error)
     */
    Optional<Long> insert(Booking booking, UUID captureKey);

    void update(long id, Booking booking);

    void delete(long id);

    Optional<AccountRef> findAccount(long id);

    Optional<CategoryRef> findCategory(long id);

    /** Balance from the single balance rule (view {@code account_movement}), over bookings dated up to {@code asOf}. */
    Money balance(long accountId, LocalDate asOf);

    /** Balance over all bookings of the account. */
    Money balance(long accountId);
}
