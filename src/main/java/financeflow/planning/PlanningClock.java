package financeflow.planning;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * "Today" for planning (ADR-0009 §2): the date in Europe/Berlin from an injected {@link Clock}, so tests can set it.
 * The server itself runs on UTC; between midnight and 1 or 2 a.m. the dates differ.
 */
@Component
public class PlanningClock {

    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private final Clock clock;

    PlanningClock(ObjectProvider<Clock> clock) {
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    public LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }
}
