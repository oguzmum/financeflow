package financeflow.planning.domain;

import java.time.LocalDate;

/** Which standing order (and due date) produced a booking. */
public record BookingOrigin(long bookingId, long standingOrderId, String standingOrderName, LocalDate dueDate) {}
