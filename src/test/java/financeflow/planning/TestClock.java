package financeflow.planning;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** A clock tests can set, so "today" (Europe/Berlin) is under their control (ADR-0009 §2). */
public final class TestClock extends Clock {

    private Instant now = Instant.parse("2026-05-10T10:00:00Z");

    /** Noon in Germany on {@code date}. */
    public synchronized void setToday(LocalDate date) {
        now = date.atTime(12, 0).atZone(PlanningClock.ZONE).toInstant();
    }

    public synchronized void setInstant(Instant instant) {
        now = instant;
    }

    @Override
    public synchronized Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException();
    }

    /** Import it into a {@code @SpringBootTest} to replace the system clock. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        TestClock clock() {
            return new TestClock();
        }
    }
}
