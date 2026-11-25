package financeflow.planning.domain;

/**
 * A financing request was rejected (WP-42, ADR-0010). Like {@link StandingOrderRuleViolation}: the message is German
 * and goes to the user as is; {@link #rule()} is stable for code and tests. Rules of the produced bookings are the
 * ledger's and come as {@code LedgerRuleViolation}.
 */
public class FinancingRuleViolation extends RuntimeException {

    public enum Rule {
        /** Invalid data: name, amounts, dates, terms, extra payments, balance checks. */
        FINANCING_INVALID,
        /** The installment doesn't cover the interest of a period (ADR-0010 §2.4). */
        INSTALLMENT_TOO_LOW,
        FINANCING_NOT_FOUND,
        /** Its bookings still exist, so it can't be deleted. */
        FINANCING_IN_USE,
        /** The date isn't a payment of the financing, or lies before its {@code bookFrom}. */
        PAYMENT_INVALID,
        /** The Idempotency-Key was already used for different content. */
        CAPTURE_KEY_REUSED
    }

    private final Rule rule;

    public FinancingRuleViolation(Rule rule, String message) {
        super(message);
        this.rule = rule;
    }

    public Rule rule() {
        return rule;
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new FinancingRuleViolation(Rule.FINANCING_INVALID, message);
        }
    }
}
