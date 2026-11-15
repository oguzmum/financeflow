package financeflow.ledger.domain;

/** A booking as it is in the database: its id plus its content. */
public record StoredBooking(long id, Booking booking) {}
