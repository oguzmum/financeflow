package financeflow.reporting;

/**
 * The sums the balance history offers besides single accounts (WP-43), always within one scope (ADR-0003). The same
 * three as the projection (WP-41): Liquide and Depots split Gesamtvermögen by each account's own kind. Closed accounts
 * count too, for the months they held money.
 */
public enum BalanceGroup {
    /** Gesamtvermögen: every account of the scope. */
    TOTAL,
    /** Liquide: checking, savings and cash accounts, sub-accounts included. */
    LIQUID,
    /** Depots: brokerage accounts; their market value (WP-49) comes on top of the booked balance. */
    BROKERAGE;

    static final String BROKERAGE_KIND = "brokerage";

    /** @param kind the account's kind as stored ({@code account.kind}) */
    boolean includes(String kind) {
        return switch (this) {
            case TOTAL -> true;
            case LIQUID -> !BROKERAGE_KIND.equals(kind);
            case BROKERAGE -> BROKERAGE_KIND.equals(kind);
        };
    }
}
