package financeflow.planning;

/** A projection request that can't be answered (WP-41): unknown or closed account, invalid horizon. */
public class InvalidProjectionRequest extends RuntimeException {

    /** @param message German, for the user */
    InvalidProjectionRequest(String message) {
        super(message);
    }
}
