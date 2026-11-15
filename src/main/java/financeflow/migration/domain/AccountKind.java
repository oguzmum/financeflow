package financeflow.migration.domain;

/** Account kinds of the target ledger (ADR-0003), as written in the migration file. */
public enum AccountKind {
    CHECKING,
    SAVINGS,
    CASH,
    BROKERAGE
}
