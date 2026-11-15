package financeflow.migration;

import java.time.Instant;
import java.util.UUID;

/**
 * One analyzed upload (ADR-0008 §5, state diagram state-import-batch.md). Immutable after analysis: a change to the
 * file or the export means a new upload. Held in memory only.
 */
public record ImportBatch(UUID id, State state, Preview preview, String failure, Instant lastUsed) {

    public enum State {
        BLOCKED,
        READY,
        COMMITTING,
        COMMITTED,
        FAILED,
        DISCARDED
    }

    ImportBatch with(State newState, String newFailure, Instant now) {
        return new ImportBatch(id, newState, preview, newFailure, now);
    }
}
