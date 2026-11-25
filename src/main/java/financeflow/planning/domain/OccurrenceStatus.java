package financeflow.planning.domain;

/** What happened to (or will happen to) one due date of a standing order. */
public enum OccurrenceStatus {
    /** Not booked yet: due later, or the generator hasn't booked it yet (e.g. a booking error). */
    PLANNED,
    /** Its booking exists. */
    BOOKED,
    /** Not executed: skipped, or its booking was deleted. Never booked again, counts in no sum. */
    SKIPPED,
    /** Before the order's {@code bookFrom}: shown, but never booked (ADR-0009 §4). */
    NOT_BOOKED
}
