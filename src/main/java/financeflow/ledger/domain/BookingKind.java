package financeflow.ledger.domain;

/** ADR-0002 §1. Stored as lower-case text in {@code booking.kind}. */
public enum BookingKind {
    INCOME,
    EXPENSE,
    TRANSFER,
    CORRECTION
}
