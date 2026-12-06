package financeflow.planning;

import financeflow.ledger.CaptureSettings;
import financeflow.ledger.domain.CaptureState;
import java.time.LocalDate;
import org.springframework.stereotype.Component;

/**
 * From which day standing orders and financings may book, given the capture toggle (WP-53, PLAN-2026-12 Q19).
 *
 * <ul>
 *   <li>Off: from tomorrow. Nothing up to today is booked; those due dates are {@code not_booked}, so the projection
 *       shows no "not booked" warning for them. Upcoming ones stay planned, so overview and projection still work from
 *       the plan.
 *   <li>On: from the day it was switched on. The months Money Manager delivered meanwhile are never booked again.
 * </ul>
 *
 * The repositories apply it to every order and financing they load ({@code bookFrom} = the later of both), so the
 * generator, the overview, the projection and the API all see the same date.
 */
@Component
public class BookingWindow {

    private final CaptureSettings capture;
    private final PlanningClock clock;

    BookingWindow(CaptureSettings capture, PlanningClock clock) {
        this.capture = capture;
        this.clock = clock;
    }

    public boolean isOpen() {
        return capture.isEnabled();
    }

    /** The earliest due date that may be booked. */
    public LocalDate bookableFrom() {
        CaptureState state = capture.state();
        return state.enabled() ? state.enabledSince() : clock.today().plusDays(1);
    }
}
