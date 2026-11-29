package financeflow.ledger.domain;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * Count, sum and date range of a set of bookings, for the previews of a category merge, move or re-assignment (WP-45).
 *
 * @param first {@code null} when there are no bookings
 * @param last {@code null} when there are no bookings
 */
public record BookingStats(int count, Money sum, LocalDate first, LocalDate last) {

    public static final BookingStats NONE = new BookingStats(0, Money.ZERO, null, null);
}
