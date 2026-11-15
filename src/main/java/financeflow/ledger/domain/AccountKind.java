package financeflow.ledger.domain;

/** ADR-0003. Stored as lower-case text in {@code account.kind}. */
public enum AccountKind {
    CHECKING,
    SAVINGS,
    CASH,
    BROKERAGE
}
