package financeflow.ledger.domain;

/** Whose money an account holds (ADR-0003). Stored as lower-case text in {@code account.scope}. */
public enum AccountScope {
    PRIVATE,
    BUSINESS
}
