package financeflow.reporting;

/** A balance history request that can't be answered: an unknown account. */
public class InvalidBalanceHistoryRequest extends RuntimeException {

    /** @param message German, for the user */
    InvalidBalanceHistoryRequest(String message) {
        super(message);
    }
}
