package financeflow.planning.domain;

/**
 * A car cost request was rejected (WP-47). Like {@link SavingsPlanViolation} an input error of one field of the request
 * ({@link #field()} in JSON notation, e.g. {@code acquisition.balloon}), answered with {@code 400} and the German
 * message as the field's message; {@link Rule#CAR_NOT_FOUND} is a {@code 404}.
 */
public class CarCostViolation extends RuntimeException {

    public enum Rule {
        /** Invalid input of one field. */
        CAR_COST_INVALID,
        /** The car doesn't exist (any more). */
        CAR_NOT_FOUND
    }

    private final Rule rule;
    private final String field;

    public CarCostViolation(String field, String message) {
        this(Rule.CAR_COST_INVALID, field, message);
    }

    private CarCostViolation(Rule rule, String field, String message) {
        super(message);
        this.rule = rule;
        this.field = field;
    }

    public static CarCostViolation notFound(long id) {
        return new CarCostViolation(Rule.CAR_NOT_FOUND, "id", "Das Auto " + id + " gibt es nicht (mehr).");
    }

    public Rule rule() {
        return rule;
    }

    /** The request field in JSON notation. */
    public String field() {
        return field;
    }

    static void require(boolean condition, String field, String message) {
        if (!condition) {
            throw new CarCostViolation(field, message);
        }
    }
}
