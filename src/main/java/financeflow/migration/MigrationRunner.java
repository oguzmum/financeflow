package financeflow.migration;

import financeflow.ledger.AccountService;
import financeflow.ledger.BookingService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.LedgerStatus;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountScope;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.NewAccount;
import financeflow.ledger.domain.NewCategory;
import financeflow.migration.MappingChoice.ToAccount;
import financeflow.migration.MappingChoice.ToCategory;
import financeflow.migration.Preview.Replaced;
import financeflow.migration.Preview.ReplacedBooking;
import financeflow.migration.domain.AccountDef;
import financeflow.migration.domain.BookingInPeriod;
import financeflow.migration.domain.CategoryDef;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.IgnoredLine;
import financeflow.migration.domain.ImportCoverage;
import financeflow.migration.domain.ImportLineage;
import financeflow.migration.domain.ImportMappings;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.domain.MappingRule;
import financeflow.migration.domain.MigrationPlan;
import financeflow.migration.domain.Months;
import financeflow.migration.domain.NewImportRun;
import financeflow.migration.domain.PlannedBooking;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.SubcategoryDef;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Steps 9-10 of the import pipeline (ADR-0008 §2, ADR-0013): writes a plan through ledger's public API and records the
 * import and its lineage. Dry run and commit run exactly this code; the caller decides whether the surrounding
 * transaction commits. It must be rolled back whenever the returned preview has problems.
 *
 * <ul>
 *   <li>First import: empty ledger, accounts and categories from the file, its mappings and ignore list are stored.
 *   <li>Later import: gap rule, closed accounts, then every booking in the period is deleted (replace), new accounts
 *       from the wizard are created, the chosen mappings stored.
 * </ul>
 *
 * <p>A ledger rule violation on one booking is reported and the run continues (savepoint per booking), so the preview
 * lists all of them. A database error stops the run.
 */
@Component
class MigrationRunner {

    static final String LEDGER_NOT_EMPTY = "Die Datenbank hat schon Daten. Die Migrationsdatei gilt nur für den ersten"
            + " Import in die leere Datenbank; für weitere Importe nur den Export hochladen.";
    static final String FIRST_NEEDS_FILE =
            "Die Datenbank ist leer. Der erste Import braucht neben dem Export die Migrationsdatei.";

    /** "All bookings": balances in the preview include everything, also future-dated bookings. */
    private static final LocalDate END_OF_TIME = LocalDate.of(9999, 12, 31);

    private final AccountService accounts;
    private final CategoryService categories;
    private final BookingService bookings;
    private final LedgerStatus ledger;
    private final ImportLineage lineage;
    private final ImportMappings mappings;
    private final TransactionTemplate savepoint;

    MigrationRunner(
            AccountService accounts,
            CategoryService categories,
            BookingService bookings,
            LedgerStatus ledger,
            ImportLineage lineage,
            ImportMappings mappings,
            PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.categories = categories;
        this.bookings = bookings;
        this.ledger = ledger;
        this.lineage = lineage;
        this.mappings = mappings;
        this.savepoint = new TransactionTemplate(transactions);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    /** Must be called inside a transaction. */
    Preview run(ImportJob job) {
        lineage.lock();
        return job.firstImport() ? first(job) : later(job);
    }

    // --- first import (ADR-0008 + ADR-0013 §1) -----------------------------------------------------------------------

    private Preview first(ImportJob job) {
        MigrationPlan plan = job.plan();
        List<ImportProblem> problems = new ArrayList<>();
        if (!ledger.isEmpty()) {
            // the migration file only runs into an empty ledger, so a second first import is blocked as a whole
            problems.add(ImportProblem.general(Type.LEDGER_NOT_EMPTY, LEDGER_NOT_EMPTY));
            return preview(job, List.of(), null, problems);
        }
        Map<String, Long> accountIds = new LinkedHashMap<>();
        try {
            createAccounts(plan.file().accounts(), accountIds);
            Map<CategoryPath, Long> categoryIds = createCategories(plan.file().categories());
            long runId = lineage.startRun(newRun(job, 0));
            for (PlannedBooking planned : plan.bookings()) {
                book(runId, planned, accountIds::get, categoryIds::get, problems);
            }
            archiveCategories(plan.file().categories(), categoryIds);
            recordIgnored(runId, plan);
            closeAccounts(plan.file().accounts(), accountIds, problems);
            // ADR-0013 §6: from now on the mappings live in the database
            for (AccountDef def : plan.file().accounts()) {
                def.sourceNames().forEach(name -> mappings.saveAccount(name, accountIds.get(def.name())));
            }
            for (MappingRule rule : plan.file().mappings()) {
                mappings.saveCategory(rule.source(), categoryIds.get(rule.target()));
            }
            plan.file().ignore().forEach(mappings::saveIgnoreRule);
            checkLineage(runId, plan, problems);
        } catch (DataAccessException e) {
            problems.add(ImportProblem.general(Type.DATABASE, "database error: " + rootMessage(e)));
            return preview(job, List.of(), null, problems);
        }
        List<AccountPreview> rows = new ArrayList<>();
        for (AccountDef def : plan.file().accounts()) {
            rows.add(accountPreview(def.name(), accountIds.get(def.name()), def.closedOn(), true));
        }
        return preview(job, rows, null, problems);
    }

    // --- later import (ADR-0013) -------------------------------------------------------------------------------------

    private Preview later(ImportJob job) {
        MigrationPlan plan = job.plan();
        List<ImportProblem> problems = new ArrayList<>();
        if (ledger.isEmpty()) {
            problems.add(ImportProblem.general(Type.FILE, FIRST_NEEDS_FILE));
            return preview(job, List.of(), null, problems);
        }
        try {
            // §3 gap rule, against what is committed right now (under the lock)
            List<ImportCoverage.Covered> covered = lineage.runs().stream()
                    .map(r -> new ImportCoverage.Covered(r.period(), r.incomplete()))
                    .toList();
            ImportCoverage.problems(covered, job.period())
                    .forEach(p -> problems.add(ImportProblem.general(Type.GAP, p)));

            // new accounts first: the planner already maps onto their names
            Set<Long> created = createChosenAccounts(job.choices(), problems);
            if (!problems.isEmpty()) {
                return preview(job, List.of(), null, problems);
            }
            LedgerNames names = names();
            List<BookingInPeriod> toReplace = lineage.bookingsIn(job.period());
            closedAccounts(plan, toReplace, names, problems);
            if (!problems.isEmpty()) {
                return preview(job, List.of(), null, problems);
            }

            // §4 replace: every booking in the period goes first
            for (BookingInPeriod booking : toReplace) {
                try {
                    savepoint.executeWithoutResult(status -> bookings.delete(booking.id()));
                } catch (LedgerRuleViolation e) {
                    problems.add(ImportProblem.general(Type.LEDGER_RULE, e.getMessage()));
                }
            }
            lineage.deleteRejectedIn(job.period());
            Replaced replaced = replaced(job, toReplace, names);

            long runId = lineage.startRun(newRun(job, toReplace.size()));
            for (PlannedBooking planned : plan.bookings()) {
                book(runId, planned, names::accountId, names::categoryId, problems);
            }
            recordIgnored(runId, plan);
            saveChoices(job.choices(), names);
            checkLineage(runId, plan, problems);

            List<AccountPreview> rows = new ArrayList<>();
            for (AccountDetails a : accounts.list()) {
                rows.add(accountPreview(a.name(), a.id(), a.closedOn(), created.contains(a.id())));
            }
            return preview(job, rows, replaced, problems);
        } catch (DataAccessException e) {
            problems.add(ImportProblem.general(Type.DATABASE, "database error: " + rootMessage(e)));
            return preview(job, List.of(), null, problems);
        }
    }

    /** Creates each new account once, also if two Money Manager names were mapped onto the same new name. */
    private Set<Long> createChosenAccounts(List<MappingChoice> choices, List<ImportProblem> problems) {
        Set<Long> created = new HashSet<>();
        Set<String> done = new HashSet<>();
        for (MappingChoice choice : choices) {
            if (choice instanceof MappingChoice.NewAccount n && done.add(lower(n.name()))) {
                try {
                    savepoint.executeWithoutResult(status ->
                            created.add(accounts.create(new NewAccount(n.name(), n.kind(), n.scope(), n.parentId()))));
                } catch (LedgerRuleViolation e) {
                    problems.add(ImportProblem.general(
                            Type.LEDGER_RULE, "Neues Konto '" + n.name() + "': " + e.getMessage()));
                }
            }
        }
        return created;
    }

    /** §4: a closed account's balance can't change, so neither new rows nor replaced bookings may touch one. */
    private static void closedAccounts(
            MigrationPlan plan, List<BookingInPeriod> toReplace, LedgerNames names, List<ImportProblem> problems) {
        Map<String, Integer> rowsByClosed = new TreeMap<>();
        for (PlannedBooking b : plan.bookings()) {
            for (String account : b.toAccount() == null ? List.of(b.account()) : List.of(b.account(), b.toAccount())) {
                Long id = names.accountId(account);
                if (id != null && names.account(id).isClosed()) {
                    rowsByClosed.merge(account, 1, Integer::sum);
                }
            }
        }
        rowsByClosed.forEach((account, count) -> problems.add(ImportProblem.general(
                Type.CLOSED_ACCOUNT,
                "Das Konto '" + account + "' ist in FinanceFlow geschlossen (seit "
                        + Months.date(names.account(names.accountId(account)).closedOn()) + "), der Export hat aber "
                        + count + (count == 1 ? " Buchung" : " Buchungen") + " darauf.")));

        Map<String, Integer> replacedByClosed = new TreeMap<>();
        for (BookingInPeriod b : toReplace) {
            for (Long id : b.toAccountId() == null ? List.of(b.accountId()) : List.of(b.accountId(), b.toAccountId())) {
                if (names.account(id).isClosed()) {
                    replacedByClosed.merge(names.account(id).name(), 1, Integer::sum);
                }
            }
        }
        replacedByClosed.forEach((account, count) -> problems.add(ImportProblem.general(
                Type.CLOSED_ACCOUNT,
                "Im Zeitraum " + (count == 1 ? "liegt eine Buchung" : "liegen " + count + " Buchungen")
                        + " auf dem geschlossenen Konto '" + account + "'. Ein Zeitraum mit Buchungen auf einem"
                        + " geschlossenen Konto lässt sich nicht ersetzen.")));
    }

    private static Replaced replaced(ImportJob job, List<BookingInPeriod> toReplace, LedgerNames names) {
        int imported = 0;
        List<ReplacedBooking> others = new ArrayList<>();
        for (BookingInPeriod b : toReplace) {
            if (b.imported()) {
                imported++;
                continue;
            }
            String counterpart = b.toAccountId() != null
                    ? names.account(b.toAccountId()).name()
                    : b.categoryId() != null ? names.path(b.categoryId()).toString() : null;
            others.add(new ReplacedBooking(
                    b.date(), b.kind(), b.amount(), names.account(b.accountId()).name(), counterpart, b.note()));
        }
        return new Replaced(job.period().from(), job.period().to(), imported, others);
    }

    private void saveChoices(List<MappingChoice> choices, LedgerNames names) {
        for (MappingChoice choice : choices) {
            switch (choice) {
                case ToAccount a -> mappings.saveAccount(a.sourceName(), a.accountId());
                case MappingChoice.NewAccount n -> mappings.saveAccount(n.sourceName(), newAccountId(names, n.name()));
                case ToCategory c -> mappings.saveCategory(c.source(), c.categoryId());
            }
        }
    }

    /** The account created for this name; matched ignoring case like the ledger's uniqueness. */
    private static long newAccountId(LedgerNames names, String name) {
        Long exact = names.accountId(name);
        if (exact != null) {
            return exact;
        }
        throw new IllegalStateException("new account '" + name + "' not found");
    }

    LedgerNames names() {
        return new LedgerNames(accounts.list(), categories.list());
    }

    // --- shared ------------------------------------------------------------------------------------------------------

    private static NewImportRun newRun(ImportJob job, int replaced) {
        MigrationPlan plan = job.plan();
        return new NewImportRun(
                job.fileName(),
                job.period(),
                job.incomplete(),
                job.firstImport(),
                plan.dataLines(),
                (int) plan.count(BookingKind.INCOME),
                (int) plan.count(BookingKind.EXPENSE),
                (int) plan.count(BookingKind.TRANSFER),
                (int) plan.count(BookingKind.CORRECTION),
                plan.ignored().size(),
                replaced);
    }

    private void recordIgnored(long runId, MigrationPlan plan) {
        for (IgnoredLine line : plan.ignored()) {
            lineage.rejected(runId, line.lineNo(), line.raw(), line.date(), "ignored: " + line.reason());
        }
    }

    private void checkLineage(long runId, MigrationPlan plan, List<ImportProblem> problems) {
        int count = lineage.count(runId);
        if (problems.isEmpty() && count != plan.dataLines()) {
            problems.add(ImportProblem.general(
                    Type.DATABASE, "internal: lineage has " + count + " rows for " + plan.dataLines() + " lines"));
        }
    }

    private AccountPreview accountPreview(String name, long id, LocalDate closedOn, boolean created) {
        Money balance = bookings.balance(id, END_OF_TIME);
        Money atClose = closedOn == null ? null : bookings.balance(id, closedOn);
        return new AccountPreview(name, balance, closedOn, atClose, created);
    }

    private void createAccounts(List<AccountDef> defs, Map<String, Long> ids) {
        Map<String, Long> byLowerName = new HashMap<>();
        // parents first; the file allows only one level (ADR-0003)
        List<AccountDef> ordered = defs.stream()
                .sorted(Comparator.comparing(d -> d.parent() != null))
                .toList();
        for (AccountDef def : ordered) {
            Long parentId = def.parent() == null ? null : byLowerName.get(lower(def.parent()));
            long id = accounts.create(new NewAccount(
                    def.name(),
                    financeflow.ledger.domain.AccountKind.valueOf(def.kind().name()),
                    AccountScope.valueOf(def.scope().name()),
                    parentId));
            ids.put(def.name(), id);
            byLowerName.put(lower(def.name()), id);
        }
    }

    /**
     * Creates the whole tree unarchived: the ledger rejects new bookings on archived categories (C7), but the
     * historical bookings are exactly what archived categories are for. {@link #archiveCategories} archives them after.
     */
    private Map<CategoryPath, Long> createCategories(List<CategoryDef> defs) {
        Map<CategoryPath, Long> ids = new HashMap<>();
        for (CategoryDef def : defs) {
            financeflow.ledger.domain.CategoryKind kind =
                    financeflow.ledger.domain.CategoryKind.valueOf(def.kind().name());
            long mainId = categories.create(new NewCategory(
                    def.name(),
                    kind,
                    null,
                    def.costType() == null
                            ? null
                            : financeflow.ledger.domain.CostType.valueOf(
                                    def.costType().name()),
                    false));
            ids.put(new CategoryPath(def.kind(), def.name(), null), mainId);
            for (SubcategoryDef sub : def.subcategories()) {
                long subId = categories.create(new NewCategory(sub.name(), kind, mainId, null, false));
                ids.put(new CategoryPath(def.kind(), def.name(), sub.name()), subId);
            }
        }
        return ids;
    }

    private void archiveCategories(List<CategoryDef> defs, Map<CategoryPath, Long> ids) {
        for (CategoryDef def : defs) {
            if (def.archived()) {
                categories.archive(ids.get(new CategoryPath(def.kind(), def.name(), null)));
            }
            for (SubcategoryDef sub : def.subcategories()) {
                if (sub.archived()) {
                    categories.archive(ids.get(new CategoryPath(def.kind(), def.name(), sub.name())));
                }
            }
        }
    }

    private void book(
            long runId,
            PlannedBooking planned,
            Function<String, Long> accountIds,
            Function<CategoryPath, Long> categoryIds,
            List<ImportProblem> problems) {
        int lineNo = planned.sources().getFirst().lineNo();
        try {
            savepoint.executeWithoutResult(status -> {
                long id = bookings.create(toBooking(planned, accountIds, categoryIds), null);
                for (SourceRow source : planned.sources()) {
                    lineage.imported(
                            runId,
                            source.lineNo(),
                            source.raw(),
                            source.record().period().toLocalDate(),
                            id);
                }
            });
        } catch (LedgerRuleViolation e) {
            problems.add(new ImportProblem(Type.LEDGER_RULE, lineNo, e.getMessage()));
        }
    }

    private static Booking toBooking(
            PlannedBooking p, Function<String, Long> accountIds, Function<CategoryPath, Long> categoryIds) {
        long account = accountIds.apply(p.account());
        return switch (p.kind()) {
            case INCOME ->
                Booking.income(
                        p.date(), p.amount(), account, categoryIds.apply(p.category()), p.note(), p.description());
            case EXPENSE ->
                Booking.expense(
                        p.date(), p.amount(), account, categoryIds.apply(p.category()), p.note(), p.description());
            case TRANSFER ->
                Booking.transfer(
                        p.date(), p.amount(), account, accountIds.apply(p.toAccount()), p.note(), p.description());
            case CORRECTION ->
                Booking.correction(p.date(), p.amount(), account, p.direction(), p.note(), p.description());
        };
    }

    /** Sub-accounts first, each on its own date; closing a parent would otherwise close them on the parent's date. */
    private void closeAccounts(List<AccountDef> defs, Map<String, Long> ids, List<ImportProblem> problems) {
        List<AccountDef> closed = defs.stream()
                .filter(d -> d.closedOn() != null)
                .sorted(Comparator.comparing(d -> d.parent() == null))
                .toList();
        for (AccountDef def : closed) {
            try {
                savepoint.executeWithoutResult(status -> accounts.close(ids.get(def.name()), def.closedOn()));
            } catch (LedgerRuleViolation e) {
                problems.add(ImportProblem.general(Type.LEDGER_RULE, e.getMessage()));
            }
        }
    }

    private static Preview preview(
            ImportJob job, List<AccountPreview> rows, Replaced replaced, List<ImportProblem> problems) {
        MigrationPlan plan = job.plan();
        boolean failedEarly =
                problems.stream().anyMatch(p -> p.type() == Type.DATABASE || p.type() == Type.LEDGER_NOT_EMPTY);
        return new Preview(
                plan.dataLines(),
                plan.count(BookingKind.INCOME),
                plan.count(BookingKind.EXPENSE),
                plan.count(BookingKind.TRANSFER),
                plan.count(BookingKind.CORRECTION),
                plan.ignored().size(),
                failedEarly ? List.of() : rows,
                problems,
                "",
                new Preview.Period(
                        job.fileName(), job.period().from(), job.period().to(), job.incomplete()),
                job.firstImport(),
                replaced,
                List.of(),
                List.of(),
                List.of());
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage();
    }
}
