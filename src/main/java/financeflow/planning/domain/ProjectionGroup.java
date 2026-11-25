package financeflow.planning.domain;

import financeflow.ledger.domain.AccountKind;

/**
 * The sums the projection offers besides single accounts (WP-41), always within one scope (ADR-0003). Liquide and
 * Depots split Gesamtvermögen by each account's own kind.
 */
public enum ProjectionGroup {
    /** Gesamtvermögen: every open account of the scope. */
    TOTAL,
    /** Liquide: checking, savings and cash accounts, sub-accounts included. */
    LIQUID,
    /** Depots: brokerage accounts, with their booked balance only (no market value until WP-49). */
    BROKERAGE;

    public boolean includes(AccountKind kind) {
        return switch (this) {
            case TOTAL -> true;
            case LIQUID -> kind != AccountKind.BROKERAGE;
            case BROKERAGE -> kind == AccountKind.BROKERAGE;
        };
    }
}
