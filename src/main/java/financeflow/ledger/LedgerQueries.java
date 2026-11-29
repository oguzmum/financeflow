package financeflow.ledger;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;

/**
 * Read side of the ledger for its own screens (account list, transaction list). Balances come from the
 * {@code account_movement} view, so the ADR-0002 sign rules live in one place.
 */
public interface LedgerQueries {

    /** Balance per account over all bookings dated up to {@code asOf}; accounts without bookings are missing. */
    Map<Long, Money> balances(LocalDate asOf);

    /**
     * The balance history of several accounts in one query (WP-49): per account, the balance at the end of every day
     * with bookings up to {@code upTo}. The balance on any day {@code d} is the entry at or before {@code d}
     * ({@code floorEntry}), 0 before the first one. Accounts without bookings are missing.
     */
    Map<Long, NavigableMap<LocalDate, Money>> balanceTimelines(Collection<Long> accountIds, LocalDate upTo);

    Optional<BookingView> booking(long id);

    /** @param after {@code null} for the first page */
    BookingSlice bookings(BookingFilter filter, BookingSlice.Position after, int limit);
}
