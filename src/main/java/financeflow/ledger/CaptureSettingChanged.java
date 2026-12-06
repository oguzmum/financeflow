package financeflow.ledger;

import financeflow.ledger.domain.CaptureState;

/** Published when capture was switched on or off (WP-53); {@code planning} books what is due once it is on. */
public record CaptureSettingChanged(CaptureState state) {}
