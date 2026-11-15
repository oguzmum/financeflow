package financeflow.ledger.domain;

/**
 * An account to create. Always created open; closing is a separate step with its own rules (ADR-0003 rules 13-15).
 *
 * @param parentId the parent's id for a sub-account, or {@code null}; a sub-account must have its parent's scope
 */
public record NewAccount(String name, AccountKind kind, AccountScope scope, Long parentId) {}
