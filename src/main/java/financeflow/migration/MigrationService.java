package financeflow.migration;

import financeflow.ledger.LedgerStatus;
import financeflow.migration.ImportBatch.State;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.domain.MigrationFileReader;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.MigrationPlan;
import financeflow.migration.domain.MigrationPlanner;
import financeflow.migration.domain.PlanResult;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one-time Money Manager migration (ADR-0008, FR-IMP-1 to FR-IMP-4): analyze → preview → confirm or discard.
 *
 * <ul>
 *   <li>{@link #analyze}: reads both files, plans, and runs the whole migration in a transaction that is always rolled
 *       back (dry run). The preview is therefore exactly what Confirm will write.
 *   <li>{@link #commit}: runs the same code again in one transaction that commits only without problems
 *       (all-or-nothing, QA-2). Double-clicking Confirm is harmless: only a {@code READY} batch commits, and a
 *       database advisory lock plus the "ledger is empty" guard stop any second run.
 *   <li>No deduplication (ADR-0008 §3): two identical coffees are two bookings. A second import is blocked as a whole
 *       because the ledger isn't empty any more; undo is the reset script (ADR-0008 §6).
 * </ul>
 *
 * <p>One batch at a time, in memory only. A batch not confirmed within {@link #EXPIRY} is discarded.
 */
@Service
public class MigrationService {

    static final Duration EXPIRY = Duration.ofHours(1);

    private final SourceReader sourceReader;
    private final MigrationFileReader fileReader;
    private final MigrationRunner runner;
    private final LedgerStatus ledger;
    private final TransactionTemplate transaction;
    private final Clock clock;

    private ImportBatch batch; // guarded by this
    private MigrationPlan plan; // the current batch's plan, guarded by this

    MigrationService(
            SourceReader sourceReader,
            MigrationFileReader fileReader,
            MigrationRunner runner,
            LedgerStatus ledger,
            PlatformTransactionManager transactions,
            ObjectProvider<Clock> clock) {
        this.sourceReader = sourceReader;
        this.fileReader = fileReader;
        this.runner = runner;
        this.ledger = ledger;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    /**
     * Analyzes an upload and replaces the current batch (FR-IMP-1). Never writes: every problem ends up in the preview.
     *
     * @param csv the Money Manager export
     * @param migrationFile the private migration file (YAML)
     * @throws IllegalStateException while another batch is being committed
     */
    public synchronized ImportBatch analyze(byte[] csv, byte[] migrationFile) {
        if (batch != null && batch.state() == State.COMMITTING) {
            throw new IllegalStateException("an import is being committed right now");
        }
        Instant now = clock.instant();
        Preview preview;
        MigrationPlan newPlan = null;

        MigrationFileResult file = fileReader.read(migrationFile);
        SourceReadResult source = sourceReader.read(csv);
        if (!file.isValid()) {
            List<ImportProblem> problems = new ArrayList<>();
            file.problems().forEach(p -> problems.add(ImportProblem.general(Type.FILE, "migration file: " + p)));
            preview = blocked(source.dataLines(), problems, "");
        } else {
            PlanResult planned = MigrationPlanner.plan(source, file.file());
            if (!planned.isOk()) {
                preview = blocked(source.dataLines(), planned.problems(), planned.unmappedYaml());
            } else {
                newPlan = planned.plan();
                preview = dryRun(newPlan);
            }
        }

        State state = preview.hasProblems() ? State.BLOCKED : State.READY;
        batch = new ImportBatch(UUID.randomUUID(), state, preview, null, now);
        plan = state == State.READY ? newPlan : null;
        return batch;
    }

    /**
     * Writes the batch (FR-IMP-3). Returns the batch in its new state: {@code COMMITTED}, or {@code FAILED} with the
     * reason (nothing was written). Calling it for a batch that is already committing or committed returns it as is. A
     * failed batch can be confirmed again (state-import-batch.md: Failed → Committing).
     *
     * @throws NoSuchElementException if {@code batchId} isn't the current batch
     * @throws IllegalStateException if the batch is blocked or discarded
     */
    public ImportBatch commit(UUID batchId) {
        MigrationPlan toWrite;
        synchronized (this) {
            ImportBatch current = current(batchId);
            switch (current.state()) {
                case COMMITTING, COMMITTED -> {
                    return current;
                }
                case BLOCKED, DISCARDED ->
                    throw new IllegalStateException(
                            "batch is " + current.state().name().toLowerCase());
                case READY, FAILED -> {}
            }
            batch = current.with(State.COMMITTING, null, clock.instant());
            toWrite = plan;
        }

        ImportBatch result;
        try {
            Preview preview = transaction.execute(status -> {
                Preview p = runner.run(toWrite);
                if (p.hasProblems()) {
                    status.setRollbackOnly();
                }
                return p;
            });
            result = preview.hasProblems()
                    ? withPreview(
                            State.FAILED,
                            preview,
                            "nothing was written: " + preview.problems().getFirst())
                    : withPreview(State.COMMITTED, preview, null);
        } catch (RuntimeException e) {
            result = batchNow().with(State.FAILED, "nothing was written: " + e.getMessage(), clock.instant());
        }
        synchronized (this) {
            batch = result;
            if (result.state() == State.COMMITTED) {
                plan = null; // a failed batch keeps its plan for a retry
            }
            return batch;
        }
    }

    /** Throws the batch away (FR-IMP-4); nothing was written. A committed batch stays committed. */
    public synchronized ImportBatch discard(UUID batchId) {
        ImportBatch current = current(batchId);
        if (current.state() == State.BLOCKED || current.state() == State.READY || current.state() == State.FAILED) {
            batch = current.with(State.DISCARDED, null, clock.instant());
            plan = null;
        }
        return batch;
    }

    /** The current batch, if any. Expires an unconfirmed batch after {@link #EXPIRY}. */
    public synchronized Optional<ImportBatch> current() {
        expire();
        return Optional.ofNullable(batch);
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private Preview dryRun(MigrationPlan dryPlan) {
        try {
            return transaction.execute(status -> {
                status.setRollbackOnly();
                return runner.run(dryPlan);
            });
        } catch (DataAccessException e) {
            return blocked(dryPlan.dataLines(), List.of(ImportProblem.general(Type.DATABASE, e.getMessage())), "");
        }
    }

    private Preview blocked(int dataLines, List<ImportProblem> problems, String unmappedYaml) {
        List<ImportProblem> all = new ArrayList<>(problems);
        if (!ledger.isEmpty()) {
            all.add(ImportProblem.general(
                    Type.LEDGER_NOT_EMPTY,
                    "the ledger already has data; the migration only runs into an empty ledger (reset it first)"));
        }
        return new Preview(dataLines, 0, 0, 0, 0, 0, List.of(), all, unmappedYaml);
    }

    private ImportBatch current(UUID batchId) {
        expire();
        if (batch == null || !batch.id().equals(batchId)) {
            throw new NoSuchElementException("no import batch " + batchId);
        }
        return batch;
    }

    private void expire() {
        if (batch != null
                && (batch.state() == State.READY || batch.state() == State.BLOCKED || batch.state() == State.FAILED)
                && batch.lastUsed().plus(EXPIRY).isBefore(clock.instant())) {
            batch = batch.with(State.DISCARDED, "expired after " + EXPIRY.toMinutes() + " minutes", clock.instant());
            plan = null;
        }
    }

    private synchronized ImportBatch batchNow() {
        return batch;
    }

    private synchronized ImportBatch withPreview(State state, Preview preview, String failure) {
        return new ImportBatch(batch.id(), state, preview, failure, clock.instant());
    }
}
