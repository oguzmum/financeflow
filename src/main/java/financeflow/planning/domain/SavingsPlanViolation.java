package financeflow.planning.domain;

/**
 * A savings-plan request was rejected (WP-46). Unlike the standing-order rules this is an input error of one field of
 * the request ({@link #field()}, e.g. {@code etfs[2].isin}, or {@code etfs} for the sum), answered with {@code 400}
 * and the German message as the field's message.
 */
public class SavingsPlanViolation extends RuntimeException {

    private final String field;

    public SavingsPlanViolation(String field, String message) {
        super(message);
        this.field = field;
    }

    /** The request field in JSON notation. */
    public String field() {
        return field;
    }
}
