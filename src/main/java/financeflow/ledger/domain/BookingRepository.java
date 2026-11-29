package financeflow.ledger.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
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

    // --- category restructuring (WP-45) ------------------------------------------------------------------------------

    /** Count, sum and dates of the bookings on any of these categories (their own bookings, not their subcategories'). */
    BookingStats statsByCategories(Collection<Long> categoryIds);

    /** Count, sum and dates of these bookings (unknown ids are left out). */
    BookingStats statsByIds(Collection<Long> bookingIds);

    /**
     * The category of each of these bookings that exists; {@code 0} for a booking without category (transfer,
     * correction).
     */
    Map<Long, Long> categoriesOf(Collection<Long> bookingIds);

    /**
     * Moves every booking of {@code fromCategoryId} to {@code toCategoryId}. A category change never changes a balance,
     * so closed accounts are included (ADR-0003 rules 13-14 stay intact).
     *
     * @return the number of bookings moved
     */
    int repointCategory(long fromCategoryId, long toCategoryId);

    /**
     * Moves those of {@code bookingIds} that are still on {@code fromCategoryId} to {@code toCategoryId}.
     *
     * @return the number of bookings moved
     */
    int reassignCategory(Collection<Long> bookingIds, long fromCategoryId, long toCategoryId);
}
