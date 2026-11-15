package financeflow.ledger.domain;

/** Direction of a balance correction (ADR-0001 §3). Stored as lower-case text in {@code booking.direction}. */
public enum CorrectionDirection {
    INCREASE,
    DECREASE
}
