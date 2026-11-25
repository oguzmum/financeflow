package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Port for what the projection reads from the bookings (WP-41). Read only. Implemented with jOOQ in the adapter. */
public interface ProjectionRepository {

    /**
     * Every account movement of a booking dated after {@code date}, signed as in the balance rule (ADR-0002): a
     * transfer yields two movements with the same source.
     */
    List<Projection.Movement> bookingsAfter(LocalDate date);

    /**
     * Per account, the net of its income (+) and expense (−) bookings dated in {@code [from, to]} that no standing
     * order or financing produced (no occurrence row points at them). Transfers and corrections don't count. Accounts
     * without such bookings are missing.
     */
    Map<Long, Money> variableNet(LocalDate from, LocalDate to);

    /** Per account, the date of its first booking of any kind. Accounts without bookings are missing. */
    Map<Long, LocalDate> firstBookingDates();
}
