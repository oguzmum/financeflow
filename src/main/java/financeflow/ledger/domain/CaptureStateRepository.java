package financeflow.ledger.domain;

/** Port for the one stored {@link CaptureState} (table {@code capture_setting}). */
public interface CaptureStateRepository {

    CaptureState load();

    void save(CaptureState state);
}
