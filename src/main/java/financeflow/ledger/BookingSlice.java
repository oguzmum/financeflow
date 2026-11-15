package financeflow.ledger;

import java.time.LocalDate;
import java.util.List;

/**
 * One page of the transaction list, newest first.
 *
 * @param next where the next page starts, {@code null} on the last page
 */
public record BookingSlice(List<BookingView> items, Position next) {

    public BookingSlice {
        items = List.copyOf(items);
    }

    /** Keyset position: the page continues after this (date, id), in descending order. */
    public record Position(LocalDate date, long id) {}
}
