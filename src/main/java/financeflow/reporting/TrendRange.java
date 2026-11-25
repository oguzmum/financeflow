package financeflow.reporting;

/** How far back a trend goes, always up to the current month. */
public enum TrendRange {
    LAST_12_MONTHS(12),
    LAST_5_YEARS(60),
    ALL(Integer.MAX_VALUE);

    private final int months;

    TrendRange(int months) {
        this.months = months;
    }

    /** Number of months including the current one. */
    int months() {
        return months;
    }
}
