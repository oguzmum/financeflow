package financeflow.portfolio.domain;

/**
 * A portfolio request was rejected (WP-49). Like the savings plan's rules an input error of one request field
 * ({@link #field()}, e.g. {@code lines[2].value}, {@code date} or {@code positions}), answered with {@code 400} and the
 * German message as the field's message; {@link #notFound()} answers {@code 404}.
 */
public class PortfolioViolation extends RuntimeException {

    private final String field;
    private final boolean notFound;

    public PortfolioViolation(String field, String message) {
        this(field, message, false);
    }

    private PortfolioViolation(String field, String message, boolean notFound) {
        super(message);
        this.field = field;
        this.notFound = notFound;
    }

    public static PortfolioViolation notFound(String message) {
        return new PortfolioViolation(null, message, true);
    }

    /** The request field in JSON notation; {@code null} for {@link #notFound()}. */
    public String field() {
        return field;
    }

    public boolean notFound() {
        return notFound;
    }
}
