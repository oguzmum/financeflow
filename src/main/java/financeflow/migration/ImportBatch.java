package financeflow.migration;

import java.time.Instant;
import java.util.UUID;

/**
 * One analyzed upload (ADR-0008 §5, ADR-0013 §7, state diagram state-import-batch.md). A changed export or migration
 * file means a new upload; mappings chosen in the wizard analyze the same upload again under the same id. Held in
 * memory only.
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
