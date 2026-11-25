package financeflow.planning.domain;

/**
 * A standing-order request was rejected. Like {@code LedgerRuleViolation}: the message is German and goes to the user
 * as is (API problem {@code detail}); {@link #rule()} is stable for code and tests. Rules the produced bookings must
 * follow are the ledger's and come as {@code LedgerRuleViolation}.
 */
public class StandingOrderRuleViolation extends RuntimeException {

    public enum Rule {
        /** Invalid order data: name, field combination by kind, dates, note. */
        STANDING_ORDER_INVALID,
        STANDING_ORDER_NOT_FOUND,
        /** Its bookings still exist, so it can't be deleted; end it instead. */
        STANDING_ORDER_IN_USE,
        /** The date isn't a due date of the order, or lies before its {@code bookFrom}. */
        OCCURRENCE_INVALID,
        /** The Idempotency-Key was already used for different content. */
        CAPTURE_KEY_REUSED
    }

    private final Rule rule;

    public StandingOrderRuleViolation(Rule rule, String message) {
        super(message);
        this.rule = rule;
    }

    public Rule rule() {
        return rule;
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new StandingOrderRuleViolation(Rule.STANDING_ORDER_INVALID, message);
        }
    }
}
