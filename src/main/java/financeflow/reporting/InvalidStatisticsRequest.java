package financeflow.reporting;

/** A statistics request that can't be answered: unknown or wrong-kind category, a year without data. */
public class InvalidStatisticsRequest extends RuntimeException {

    /** @param message German, for the user */
    InvalidStatisticsRequest(String message) {
        super(message);
    }
}
