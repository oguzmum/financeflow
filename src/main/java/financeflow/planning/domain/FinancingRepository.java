package financeflow.planning.domain;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Port for storing financings, their terms, extra payments, balance checks and payments (WP-42). jOOQ adapter. */
public interface FinancingRepository {

    /**
     * Inserts the financing with its terms and balance checks ({@code financing.id()} is ignored).
     *
     * @return the new id, or empty if a financing with this key already exists (insert skipped, no error)
     */
    Optional<Long> insert(Financing financing, UUID captureKey);

    Optional<Financing> findByCaptureKey(UUID captureKey);

    Optional<Financing> find(long id);

    /** Like {@link #find}, but locks the financing's row until the transaction ends. */
    Optional<Financing> lock(long id);

    List<Financing> findAll();

    void updateDetails(long id, String name, String note);

    /** @param message {@code null} clears it */
    void setBookingError(long id, String message);

    void delete(long id);

    /** Adds the version, or replaces the one with the same {@code validFrom}. */
    void upsertTerms(long id, FinancingTerms terms);

    void deleteTerms(long id, LocalDate validFrom);

    /** Adds the extra payment, or replaces the amount of the one on the same date. */
    void upsertExtraPayment(long id, FinancingExtraPayment payment);

    void deleteExtraPayment(long id, LocalDate dueDate);

    /** Marks every remaining extra payment of the plan as entered by hand (the plan is gone, ADR-0015 §3). */
    void keepPlannedExtraPayments(long id);

    /** Adds the check, or replaces the value of the one on the same date. */
    void upsertBalanceCheck(long id, BalanceCheck check);

    /** Stored payments of the financings, by financing id. */
    Map<Long, Map<StoredPayment.Key, StoredPayment>> payments(Collection<Long> financingIds);

    void insertPayment(StoredPayment payment);

    void deletePayment(long id, LocalDate dueDate, PaymentKind kind);

    /** Whether any booking produced by the financing still exists. */
    boolean hasBookings(long id);

    /** Origins of those bookings that a financing produced. */
    List<FinancingOrigin> origins(Collection<Long> bookingIds);

    /** How many financings book on any of these categories (WP-45). */
    int countByCategories(Collection<Long> categoryIds);

    /** A category merge (WP-45): every financing of {@code fromId} now books on {@code toId}. */
    void repointCategory(long fromId, long toId);

    /** Which financing (and payment) produced a booking. */
    record FinancingOrigin(long bookingId, long financingId, String name, LocalDate dueDate, PaymentKind kind) {}
}
