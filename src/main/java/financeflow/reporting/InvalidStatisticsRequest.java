package financeflow.reporting;

/** A statistics or period request that can't be answered: unknown or wrong-kind category, a year without data, an invalid period. */
public class InvalidStatisticsRequest extends RuntimeException {

    /** @param message German, for the user */
    InvalidStatisticsRequest(String message) {
        super(message);
    }
}
