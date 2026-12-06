package financeflow.ledger.domain;

import java.time.LocalDate;

/**
 * Whether bookings are captured in FinanceFlow (WP-53). Off while Money Manager is the source of the bookings: no
 * capture, edit or delete through the app, and standing orders and financings book nothing.
 *
 * @param enabledSince the day it was last switched on; {@code null} while off
 */
public record CaptureState(boolean enabled, LocalDate enabledSince) {

    public CaptureState {
        if (enabled && enabledSince == null) {
            throw new IllegalArgumentException("capture enabled without a date");
        }
        if (!enabled) {
            enabledSince = null;
        }
    }

    public static CaptureState off() {
        return new CaptureState(false, null);
    }

    public static CaptureState onSince(LocalDate day) {
        return new CaptureState(true, day);
    }
}
