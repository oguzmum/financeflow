package financeflow.planning.domain;

/** The fixed recurrence rules of ADR-0009 (no RRULE, no weekly). */
public enum Interval {
    MONTHLY(1),
    QUARTERLY(3),
    HALF_YEARLY(6),
    YEARLY(12);

    private final int months;

    Interval(int months) {
        this.months = months;
    }

    /** Months between two due dates. */
    public int months() {
        return months;
    }

    /** Due dates per year: 12, 4, 2 or 1. */
    public int perYear() {
        return 12 / months;
    }
}
