package financeflow.planning.domain;

/**
 * A wishlist write was rejected. The message is German and goes to the user as is (API problem {@code detail});
 * {@link #rule()} is stable for code and tests.
 */
public class WishlistRuleViolation extends RuntimeException {

    public enum Rule {
        WISH_NOT_FOUND,
        /** Invalid wish data: a date in the future, closed before it was added. */
        WISH_INVALID,
        /** The transition isn't allowed from the wish's current status (e.g. buying a dropped wish). */
        WISH_STATUS,
        /** Invalid settings: thresholds, or the planned category isn't an expense category. */
        WISHLIST_SETTINGS_INVALID
    }

    private final Rule rule;

    public WishlistRuleViolation(Rule rule, String message) {
        super(message);
        this.rule = rule;
    }

    public Rule rule() {
        return rule;
    }
}
