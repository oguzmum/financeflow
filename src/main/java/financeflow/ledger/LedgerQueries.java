package financeflow.ledger;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

/**
 * Read side of the ledger for its own screens (account list, transaction list). Balances come from the
 * {@code account_movement} view, so the ADR-0002 sign rules live in one place.
 */
public interface LedgerQueries {

    /** Balance per account over all bookings dated up to {@code asOf}; accounts without bookings are missing. */
    Map<Long, Money> balances(LocalDate asOf);

    Optional<BookingView> booking(long id);

    /** @param after {@code null} for the first page */
    BookingSlice bookings(BookingFilter filter, BookingSlice.Position after, int limit);
}
