package financeflow.ledger;

import financeflow.ledger.domain.CaptureState;
import financeflow.ledger.domain.CaptureStateRepository;
import financeflow.ledger.domain.LedgerRuleViolation;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The capture toggle (WP-53, PLAN-2026-12 Q18-Q20): a switch in the app, stored in the database, off by default.
 *
 * <p>Off means Money Manager is the only source of bookings: the API refuses to capture, edit or delete bookings and
 * balance corrections ({@link #requireEnabled()}), and {@code planning} books no standing order or financing. The
 * import, the category merge and the split tool keep writing. The day it is switched on is kept: due dates before it
 * are never booked, so nothing that came from Money Manager meanwhile is booked twice.
 */
@Service
public class CaptureSettings {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private final CaptureStateRepository repository;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    CaptureSettings(CaptureStateRepository repository, ApplicationEventPublisher events, ObjectProvider<Clock> clock) {
        this.repository = repository;
        this.events = events;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    @Transactional(readOnly = true)
    public CaptureState state() {
        return repository.load();
    }

    @Transactional(readOnly = true)
    public boolean isEnabled() {
        return repository.load().enabled();
    }

    /**
     * Switches capture on (from today, Europe/Berlin) or off. Switching on while on keeps the original day; nothing
     * changes then.
     */
    @Transactional
    public CaptureState setEnabled(boolean enabled) {
        CaptureState current = repository.load();
        if (current.enabled() == enabled) {
            return current;
        }
        CaptureState next =
                enabled ? CaptureState.onSince(LocalDate.ofInstant(clock.instant(), ZONE)) : CaptureState.off();
        repository.save(next);
        events.publishEvent(new CaptureSettingChanged(next));
        return next;
    }

    /** @throws LedgerRuleViolation {@code CAPTURE_DISABLED} while capture is off */
    public void requireEnabled() {
        if (!isEnabled()) {
            throw new LedgerRuleViolation(
                    LedgerRuleViolation.Rule.CAPTURE_DISABLED,
                    "Buchungen werden gerade nicht in FinanceFlow erfasst, sondern aus Money Manager importiert. "
                            + "Die Erfassung lässt sich auf der Seite „Import“ einschalten.");
        }
    }
}
