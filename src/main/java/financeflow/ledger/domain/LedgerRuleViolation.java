package financeflow.ledger.domain;

/**
 * A write was rejected because it would break a ledger rule. The message is German and goes to the user as is (API
 * problem {@code detail}, import preview); {@link #rule()} is stable for code and tests.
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
        ACCOUNT_BALANCE_NOT_ZERO,
        /** Invalid account data: parent rules, scope of a sub-account, duplicate name. */
        ACCOUNT_INVALID,
        /** Has bookings or sub-accounts, so it can't be deleted; close it instead. */
        ACCOUNT_IN_USE,
        /** Invalid category data: parent rules, cost type, '/' in the name, duplicate name. */
        CATEGORY_INVALID,
        /** Has bookings or subcategories, so it can't be deleted; archive it instead. */
        CATEGORY_IN_USE,
        /** Moving a subcategory under a main category that already has one with the same name (WP-45). */
        CATEGORY_NAME_CLASH,
        /** The data changed since the preview of a merge or move (WP-45); show the preview again. */
        CATEGORY_CHANGED,
        /** Capturing, editing or deleting a booking while capture is switched off (WP-53). */
        CAPTURE_DISABLED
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
