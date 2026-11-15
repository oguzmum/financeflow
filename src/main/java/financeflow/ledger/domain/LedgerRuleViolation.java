package financeflow.ledger.domain;

/**
 * A write was rejected because it would break a ledger rule. The message is meant for the user (German UI comes
 * later with the API, WP-27); {@link #rule()} is stable for code and tests.
 */
public class LedgerRuleViolation extends RuntimeException {

    /** Every rule the ledger checks in code (the rest is enforced by the database, see er-mvp.md). */
    public enum Rule {
        BOOKING_INVALID,
        BOOKING_NOT_FOUND,
        ACCOUNT_NOT_FOUND,
        CATEGORY_NOT_FOUND,
        CATEGORY_KIND_MISMATCH,
        CATEGORY_ARCHIVED,
        BOOKING_AFTER_ACCOUNT_CLOSED,
        CLOSED_ACCOUNT_BALANCE_CHANGED,
        CAPTURE_KEY_REUSED,
        ACCOUNT_ALREADY_CLOSED,
        ACCOUNT_BALANCE_NOT_ZERO
    }

    private final Rule rule;

    public LedgerRuleViolation(Rule rule, String message) {
        super(message);
        this.rule = rule;
    }

    public Rule rule() {
        return rule;
    }
}
