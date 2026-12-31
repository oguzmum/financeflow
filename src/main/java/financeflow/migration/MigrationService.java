package financeflow.migration;

import financeflow.ledger.LedgerStatus;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.migration.ImportBatch.State;
import financeflow.migration.Preview.ChosenMapping;
import financeflow.migration.Preview.UnmappedAccount;
import financeflow.migration.Preview.UnmappedCategory;
import financeflow.migration.domain.CategoryKind;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.ImportLineage;
import financeflow.migration.domain.ImportMappings;
import financeflow.migration.domain.ImportPeriod;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.domain.ImportRun;
import financeflow.migration.domain.MigrationFile;
import financeflow.migration.domain.MigrationFileReader;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.MigrationPlan;
import financeflow.migration.domain.MigrationPlanner;
import financeflow.migration.domain.PlanResult;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceMapping;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceReader;
import financeflow.migration.domain.SourceType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The Money Manager import (ADR-0008, ADR-0013, FR-IMP-1 to FR-IMP-5): analyze → (choose mappings) → preview →
 * confirm or discard.
 *
 * <ul>
 *   <li>{@link #analyze}: reads the export (and, for the first import, the migration file), plans, and runs the whole
 *       import in a transaction that is always rolled back (dry run). The preview is therefore exactly what Confirm will
 *       write, including what it replaces.
 *   <li>{@link #choose}: mappings for unmapped names of a later import; the kept export is planned and dry-run again.
 *       Nothing is written before the commit.
 *   <li>{@link #commit}: runs the same code again in one transaction that commits only without problems
 *       (all-or-nothing, QA-2). Double-clicking Confirm is harmless: only a {@code READY} batch commits, and a
 *       database advisory lock serializes imports.
 * </ul>
 *
 * <p>One batch at a time, in memory only. A batch not confirmed within {@link #EXPIRY} is discarded.
 */
@Service
public class MigrationService {

    static final Duration EXPIRY = Duration.ofHours(1);
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private final SourceReader sourceReader;
    private final MigrationFileReader fileReader;
    private final MigrationRunner runner;
    private final LedgerStatus ledger;
    private final ImportLineage lineage;
    private final ImportMappings mappings;
    private final TransactionTemplate transaction;
    private final Clock clock;

    private ImportBatch batch; // guarded by this
    private Upload upload; // the current batch's input, guarded by this
    private ImportJob job; // the current batch's job if READY or FAILED, guarded by this

    /** What was uploaded, kept so mappings can be chosen without a re-upload. */
    private record Upload(byte[] csv, String fileName, byte[] migrationFile, List<MappingChoice> choices) {}

    MigrationService(
            SourceReader sourceReader,
            MigrationFileReader fileReader,
            MigrationRunner runner,
            LedgerStatus ledger,
            ImportLineage lineage,
            ImportMappings mappings,
            PlatformTransactionManager transactions,
            ObjectProvider<Clock> clock) {
        this.sourceReader = sourceReader;
        this.fileReader = fileReader;
        this.runner = runner;
        this.ledger = ledger;
        this.lineage = lineage;
        this.mappings = mappings;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    /**
     * Analyzes an upload and replaces the current batch (FR-IMP-1). Never writes: every problem ends up in the preview.
     *
     * @param csv the Money Manager export
     * @param fileName its name, which carries the period ({@code CASHBOOK_<from>~<to>.csv}, ADR-0013 §2)
     * @param migrationFile the private migration file (YAML) for the first import, {@code null} for a later one
     * @throws IllegalStateException while another batch is being committed
     */
    public synchronized ImportBatch analyze(byte[] csv, String fileName, byte[] migrationFile) {
        checkNotCommitting();
        upload = new Upload(csv, fileName, migrationFile, List.of());
        return replaceBatch(UUID.randomUUID());
    }

    /**
     * Adds mappings chosen in the wizard to a later import's batch and analyzes it again (ADR-0013 §6). A choice for a
     * name that already has one replaces it.
     *
     * @throws NoSuchElementException if {@code batchId} isn't the current batch
     * @throws IllegalStateException if the batch isn't blocked or ready, or is a first import
     * @throws IllegalArgumentException if a choice points at a missing, archived or wrong-kind target
     */
    public synchronized ImportBatch choose(UUID batchId, List<MappingChoice> choices) {
        ImportBatch current = current(batchId);
        if (current.state() != State.BLOCKED && current.state() != State.READY) {
            throw new IllegalStateException("batch is " + current.state().name().toLowerCase(Locale.ROOT));
        }
        if (upload.migrationFile() != null) {
            throw new IllegalStateException("the first import takes its mappings from the migration file");
        }
        upload = new Upload(upload.csv(), upload.fileName(), null, merge(upload.choices(), validated(choices)));
        return replaceBatch(batchId);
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
        ImportJob toWrite;
        synchronized (this) {
            ImportBatch current = current(batchId);
            switch (current.state()) {
                case COMMITTING, COMMITTED -> {
                    return current;
                }
                case BLOCKED, DISCARDED ->
                    throw new IllegalStateException(
                            "batch is " + current.state().name().toLowerCase(Locale.ROOT));
                case READY, FAILED -> {}
            }
            batch = current.with(State.COMMITTING, null, clock.instant());
            toWrite = job;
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
            Preview shown = preview.withChoices(
                    List.of(), List.of(), batchNow().preview().chosen());
            result = preview.hasProblems()
                    ? withPreview(
                            State.FAILED,
                            shown,
                            "nothing was written: " + preview.problems().getFirst())
                    : withPreview(State.COMMITTED, shown, null);
        } catch (RuntimeException e) {
            result = batchNow().with(State.FAILED, "nothing was written: " + e.getMessage(), clock.instant());
        }
        synchronized (this) {
            batch = result;
            if (result.state() == State.COMMITTED) {
                job = null; // a failed batch keeps its job for a retry
                upload = null;
            }
            return batch;
        }
    }

    /** Throws the batch away (FR-IMP-4); nothing was written. A committed batch stays committed. */
    public synchronized ImportBatch discard(UUID batchId) {
        ImportBatch current = current(batchId);
        if (current.state() == State.BLOCKED || current.state() == State.READY || current.state() == State.FAILED) {
            batch = current.with(State.DISCARDED, null, clock.instant());
            job = null;
            upload = null;
        }
        return batch;
    }

    /** The current batch, if any. Expires an unconfirmed batch after {@link #EXPIRY}. */
    public synchronized Optional<ImportBatch> current() {
        expire();
        return Optional.ofNullable(batch);
    }

    /** All committed imports, newest first ("Bisherige Importe", ADR-0013 §5). */
    public List<ImportRun> runs() {
        return lineage.runs();
    }

    // --- analysis ----------------------------------------------------------------------------------------------------

    private ImportBatch replaceBatch(UUID id) {
        Instant now = clock.instant();
        Analysis analysis = analyze(upload, LocalDate.ofInstant(now, BERLIN));
        State state = analysis.preview().hasProblems() ? State.BLOCKED : State.READY;
        batch = new ImportBatch(id, state, analysis.preview(), null, now);
        job = state == State.READY ? analysis.job() : null;
        return batch;
    }

    private record Analysis(Preview preview, ImportJob job) {}

    private Analysis analyze(Upload in, LocalDate today) {
        SourceReadResult source = sourceReader.read(in.csv());
        boolean empty = ledger.isEmpty();
        boolean first = in.migrationFile() != null;
        List<ImportProblem> problems = new ArrayList<>();

        Optional<ImportPeriod> period = ImportPeriod.fromFileName(in.fileName());
        if (period.isEmpty()) {
            problems.add(
                    ImportProblem.general(
                            Type.PERIOD,
                            "Der Dateiname '" + in.fileName() + "' enthält keinen Zeitraum. Erwartet wird der Name, den"
                                    + " Money Manager vergibt: CASHBOOK_<von>~<bis>.csv, z. B. CASHBOOK_2026-11-01~2026-11-30.csv."));
        } else {
            period.get()
                    .shapeProblems(today, first || isBeginning(period.get()))
                    .forEach(p -> problems.add(ImportProblem.general(Type.PERIOD, p)));
        }
        if (first && !empty) {
            problems.add(ImportProblem.general(Type.LEDGER_NOT_EMPTY, MigrationRunner.LEDGER_NOT_EMPTY));
        }
        if (!first && empty) {
            problems.add(ImportProblem.general(Type.FILE, MigrationRunner.FIRST_NEEDS_FILE));
        }

        // plan
        PlanResult planned;
        MigrationFile file = null;
        LedgerNames names = null;
        List<MappingChoice> choices = in.choices();
        if (first) {
            MigrationFileResult fileResult = fileReader.read(in.migrationFile());
            if (!fileResult.isValid()) {
                fileResult
                        .problems()
                        .forEach(p -> problems.add(ImportProblem.general(Type.FILE, "migration file: " + p)));
                return new Analysis(blocked(in, source.dataLines(), period, first, today, problems, null), null);
            }
            file = fileResult.file();
            planned = MigrationPlanner.plan(
                    source, new SourceMapping(file), file, file.ignore(), true, period.orElse(null));
        } else {
            names = readOnly(runner::names);
            planned = planLater(source, names, choices, period);
            // ADR-0013 §6: a name that exists in FinanceFlow needs no question; stored with the commit like a choice
            List<MappingChoice> matched = sameNames(planned, names);
            if (!matched.isEmpty()) {
                choices = merge(matched, choices);
                planned = planLater(source, names, choices, period);
            }
        }
        problems.addAll(planned.problems());
        List<ChosenMapping> chosen = names == null ? List.of() : chosen(choices, names);
        if (!problems.isEmpty()) {
            Preview preview = blocked(in, source.dataLines(), period, first, today, problems, planned)
                    .withChoices(unmappedAccounts(planned, first), unmappedCategories(planned, first), chosen);
            return new Analysis(preview, null);
        }

        ImportJob newJob = new ImportJob(
                planned.plan(), in.fileName(), period.get(), period.get().isIncomplete(today), choices);
        Preview preview = dryRun(newJob).withChoices(List.of(), List.of(), chosen);
        return new Analysis(preview, newJob);
    }

    /** No earlier import starts before this period: the export goes back to the beginning (ADR-0013 §2). */
    private boolean isBeginning(ImportPeriod period) {
        return lineage.runs().stream().noneMatch(r -> r.period().from().isBefore(period.from()));
    }

    private PlanResult planLater(
            SourceReadResult source, LedgerNames names, List<MappingChoice> choices, Optional<ImportPeriod> period) {
        return MigrationPlanner.plan(
                source, storedMapping(names, choices), null, mappings.ignoreRules(), false, period.orElse(null));
    }

    /** Mappings for the unmapped names that an account or category in FinanceFlow has too. */
    private static List<MappingChoice> sameNames(PlanResult planned, LedgerNames names) {
        List<MappingChoice> matched = new ArrayList<>();
        planned.unmapped()
                .accounts()
                .forEach(name ->
                        names.matchAccount(name).ifPresent(id -> matched.add(new MappingChoice.ToAccount(name, id))));
        planned.unmapped()
                .categories()
                .forEach(key ->
                        names.matchCategory(key).ifPresent(id -> matched.add(new MappingChoice.ToCategory(key, id))));
        return matched;
    }

    private Preview dryRun(ImportJob dryJob) {
        try {
            return transaction.execute(status -> {
                status.setRollbackOnly();
                return runner.run(dryJob);
            });
        } catch (DataAccessException e) {
            MigrationPlan p = dryJob.plan();
            return new Preview(
                    p.dataLines(),
                    0,
                    0,
                    0,
                    0,
                    0,
                    List.of(),
                    List.of(ImportProblem.general(Type.DATABASE, e.getMessage())),
                    "",
                    new Preview.Period(
                            dryJob.fileName(),
                            dryJob.period().from(),
                            dryJob.period().to(),
                            dryJob.incomplete()),
                    dryJob.firstImport(),
                    null,
                    List.of(),
                    List.of(),
                    List.of());
        }
    }

    private static Preview blocked(
            Upload in,
            int dataLines,
            Optional<ImportPeriod> period,
            boolean first,
            LocalDate today,
            List<ImportProblem> problems,
            PlanResult planned) {
        List<ImportProblem> sorted = problems.stream()
                .sorted(Comparator.comparing(ImportProblem::type)
                        .thenComparing(ImportProblem::lineNo, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        return new Preview(
                dataLines,
                0,
                0,
                0,
                0,
                0,
                List.of(),
                sorted,
                first && planned != null ? planned.unmappedYaml() : "",
                period.map(p -> new Preview.Period(in.fileName(), p.from(), p.to(), p.isIncomplete(today)))
                        .orElse(null),
                first,
                null,
                List.of(),
                List.of(),
                List.of());
    }

    /** Stored mappings plus the wizard's choices, as names (the planner's language). */
    private SourceMapping storedMapping(LedgerNames names, List<MappingChoice> choices) {
        Map<String, String> accounts = new HashMap<>();
        mappings.accounts()
                .forEach((source, id) -> accounts.put(source, names.account(id).name()));
        Map<SourceKey, CategoryPath> categories = new HashMap<>();
        mappings.categories().forEach((source, id) -> categories.put(source, names.path(id)));
        for (MappingChoice choice : choices) {
            switch (choice) {
                case MappingChoice.ToAccount a ->
                    accounts.put(a.sourceName(), names.account(a.accountId()).name());
                case MappingChoice.NewAccount n -> accounts.put(n.sourceName(), n.name());
                case MappingChoice.ToCategory c -> categories.put(c.source(), names.path(c.categoryId()));
            }
        }
        return new SourceMapping(accounts, categories);
    }

    private static List<UnmappedAccount> unmappedAccounts(PlanResult planned, boolean first) {
        if (first) {
            return List.of();
        }
        return planned.unmapped().accounts().stream()
                .map(name ->
                        new UnmappedAccount(name, planned.unmappedAccountRows().getOrDefault(name, 0)))
                .toList();
    }

    private static List<UnmappedCategory> unmappedCategories(PlanResult planned, boolean first) {
        if (first) {
            return List.of();
        }
        return planned.unmapped().categories().stream()
                .map(key ->
                        new UnmappedCategory(key, planned.unmappedCategoryRows().getOrDefault(key, 0)))
                .toList();
    }

    private static List<ChosenMapping> chosen(List<MappingChoice> choices, LedgerNames names) {
        return choices.stream()
                .map(choice -> switch (choice) {
                    case MappingChoice.ToAccount a ->
                        new ChosenMapping(
                                a.sourceName(), names.account(a.accountId()).name(), false);
                    case MappingChoice.NewAccount n -> new ChosenMapping(n.sourceName(), n.name(), true);
                    case MappingChoice.ToCategory c ->
                        new ChosenMapping(
                                label(c.source()), names.path(c.categoryId()).toString(), false);
                })
                .toList();
    }

    /** "Exp. · Lebensmittel · Drogerie" */
    static String label(SourceKey key) {
        return key.type().label() + " · " + key.category()
                + (key.subcategory() == null ? "" : " · " + key.subcategory());
    }

    // --- choices -----------------------------------------------------------------------------------------------------

    private List<MappingChoice> validated(List<MappingChoice> choices) {
        LedgerNames names = readOnly(runner::names);
        List<MappingChoice> result = new ArrayList<>();
        for (MappingChoice choice : choices) {
            switch (choice) {
                case MappingChoice.ToAccount a -> {
                    requireSource(a.sourceName());
                    if (names.account(a.accountId()) == null) {
                        throw new IllegalArgumentException("Das Konto " + a.accountId() + " gibt es nicht.");
                    }
                    result.add(a);
                }
                case MappingChoice.NewAccount n -> {
                    requireSource(n.sourceName());
                    if (n.name() == null || n.name().isBlank() || n.kind() == null || n.scope() == null) {
                        throw new IllegalArgumentException("Ein neues Konto braucht Name, Art und Bereich.");
                    }
                    result.add(new MappingChoice.NewAccount(
                            n.sourceName(), n.name().strip(), n.kind(), n.scope(), n.parentId()));
                }
                case MappingChoice.ToCategory c -> {
                    if (c.source() == null
                            || c.source().type() == null
                            || c.source().category() == null) {
                        throw new IllegalArgumentException("Die Kombination aus Money Manager fehlt.");
                    }
                    CategoryDetails target = names.category(c.categoryId());
                    if (target == null) {
                        throw new IllegalArgumentException("Die Kategorie " + c.categoryId() + " gibt es nicht.");
                    }
                    CategoryKind expected =
                            c.source().type() == SourceType.INCOME ? CategoryKind.INCOME : CategoryKind.EXPENSE;
                    if (!target.kind().name().equals(expected.name())) {
                        throw new IllegalArgumentException("'" + target.name() + "' passt nicht zu "
                                + c.source().type().label() + ": Ausgaben auf Ausgabe-, Einnahmen auf"
                                + " Einnahme-Kategorien.");
                    }
                    if (names.isArchived(c.categoryId())) {
                        throw new IllegalArgumentException("'" + target.name() + "' ist archiviert.");
                    }
                    result.add(c);
                }
            }
        }
        return result;
    }

    private static void requireSource(String sourceName) {
        if (sourceName == null || sourceName.isBlank()) {
            throw new IllegalArgumentException("Der Kontoname aus Money Manager fehlt.");
        }
    }

    /**
     * Later choices replace earlier ones for the same name. New accounts with the same name (ignoring case) are one
     * account: all take the first spelling.
     */
    private static List<MappingChoice> merge(List<MappingChoice> earlier, List<MappingChoice> later) {
        Map<Object, MappingChoice> byKey = new LinkedHashMap<>();
        for (MappingChoice c : earlier) {
            byKey.put(key(c), c);
        }
        for (MappingChoice c : later) {
            byKey.remove(key(c)); // re-insert at the end, so the list reads in the order chosen
            byKey.put(key(c), c);
        }
        Map<String, String> spelling = new HashMap<>();
        List<MappingChoice> result = new ArrayList<>();
        for (MappingChoice c : byKey.values()) {
            if (c instanceof MappingChoice.NewAccount n) {
                String name = spelling.computeIfAbsent(n.name().toLowerCase(Locale.ROOT), k -> n.name());
                result.add(new MappingChoice.NewAccount(n.sourceName(), name, n.kind(), n.scope(), n.parentId()));
            } else {
                result.add(c);
            }
        }
        return result;
    }

    private static Object key(MappingChoice c) {
        return switch (c) {
            case MappingChoice.ToAccount a -> "account:" + a.sourceName();
            case MappingChoice.NewAccount n -> "account:" + n.sourceName();
            case MappingChoice.ToCategory k -> k.source();
        };
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private <T> T readOnly(Supplier<T> read) {
        TransactionTemplate readOnly = new TransactionTemplate(transaction.getTransactionManager());
        readOnly.setReadOnly(true);
        return readOnly.execute(status -> read.get());
    }

    private void checkNotCommitting() {
        if (batch != null && batch.state() == State.COMMITTING) {
            throw new IllegalStateException("an import is being committed right now");
        }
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
            job = null;
            upload = null;
        }
    }

    private synchronized ImportBatch batchNow() {
        return batch;
    }

    private synchronized ImportBatch withPreview(State state, Preview preview, String failure) {
        return new ImportBatch(batch.id(), state, preview, failure, clock.instant());
    }
}
