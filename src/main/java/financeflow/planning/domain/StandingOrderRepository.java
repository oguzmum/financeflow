package financeflow.planning.domain;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Port for storing standing orders, their amount versions and occurrences. Implemented with jOOQ in the adapter. */
public interface StandingOrderRepository {

    /**
     * Inserts the order with its first amount version.
     *
     * @param captureKey idempotency key (QA-12), or {@code null}
     * @return the new id, or empty if an order with this key already exists (insert skipped, no error)
     */
    Optional<Long> insert(NewStandingOrder order, LocalDate bookFrom, UUID captureKey);

    /** The order created with this key, as stored, with its own key's content for comparison. */
    Optional<StandingOrder> findByCaptureKey(UUID captureKey);

    Optional<StandingOrder> find(long id);

    /** Like {@link #find}, but locks the order's row until the transaction ends (serializes bookings per order). */
    Optional<StandingOrder> lock(long id);

    /** All orders, ended ones included. */
    List<StandingOrder> findAll();

    /** Orders that book on the account, as source or as transfer target. */
    List<StandingOrder> findByAccount(long accountId);

    void updateDetails(long id, String name, LocalDate endDate, String note);

    /** @param message {@code null} clears it */
    void setBookingError(long id, String message);

    void delete(long id);

    /** Adds the version, or replaces the amount of the version with the same {@code validFrom}. */
    void upsertAmount(long id, AmountVersion version, UUID captureKey);

    /** The amount version last written with this key: order id and version. */
    Optional<Map.Entry<Long, AmountVersion>> findAmountByCaptureKey(UUID captureKey);

    /** Stored occurrences of the orders, by order id, then due date. */
    Map<Long, Map<LocalDate, StoredOccurrence>> occurrences(Collection<Long> standingOrderIds);

    Optional<StoredOccurrence> occurrence(long id, LocalDate dueDate);

    void insertOccurrence(StoredOccurrence occurrence);

    void deleteOccurrence(long id, LocalDate dueDate);

    /** Whether any booking produced by the order still exists. */
    boolean hasBookings(long id);

    /** Origins of those bookings that a standing order produced. */
    List<BookingOrigin> origins(Collection<Long> bookingIds);

    /** How many orders, ended ones included, book on any of these categories (WP-45). */
    int countByCategories(Collection<Long> categoryIds);

    /** A category merge (WP-45): every order of {@code fromId} now books on {@code toId}. */
    void repointCategory(long fromId, long toId);
}
