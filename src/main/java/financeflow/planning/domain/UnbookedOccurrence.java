package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * A due date up to today that should have been booked but wasn't (a booking error, ADR-0009 §3). The projection
 * doesn't count it and shows a warning instead (WP-41).
 *
 * @param amount valid on the due date
 */
public record UnbookedOccurrence(StandingOrder order, LocalDate dueDate, Money amount) {}
