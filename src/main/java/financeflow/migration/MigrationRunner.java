package financeflow.migration;

import financeflow.ledger.AccountService;
import financeflow.ledger.BookingService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.LedgerStatus;
import financeflow.ledger.domain.AccountScope;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.NewAccount;
import financeflow.ledger.domain.NewCategory;
import financeflow.migration.domain.AccountDef;
import financeflow.migration.domain.CategoryDef;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.IgnoredLine;
import financeflow.migration.domain.ImportLineage;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.domain.MigrationPlan;
import financeflow.migration.domain.PlannedBooking;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.SubcategoryDef;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Steps 9-10 of the migration pipeline (ADR-0008 §2): writes a plan through ledger's public API and records lineage.
 * Dry run and commit run exactly this code; the caller decides whether the surrounding transaction commits. It must be
 * rolled back whenever the returned preview has problems.
 *
 * <p>A ledger rule violation on one booking is reported and the run continues (savepoint per booking), so the preview
 * lists all of them. A database error stops the run.
 */
@Component
class MigrationRunner {

    /** "All bookings": balances in the preview include everything, also future-dated bookings. */
    private static final LocalDate END_OF_TIME = LocalDate.of(9999, 12, 31);

    private final AccountService accounts;
    private final CategoryService categories;
    private final BookingService bookings;
    private final LedgerStatus ledger;
    private final ImportLineage lineage;
    private final TransactionTemplate savepoint;

    MigrationRunner(
            AccountService accounts,
            CategoryService categories,
            BookingService bookings,
            LedgerStatus ledger,
            ImportLineage lineage,
            PlatformTransactionManager transactions) {
        this.accounts = accounts;
        this.categories = categories;
        this.bookings = bookings;
        this.ledger = ledger;
        this.lineage = lineage;
        this.savepoint = new TransactionTemplate(transactions);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    /** Must be called inside a transaction. */
    Preview run(MigrationPlan plan) {
        List<ImportProblem> problems = new ArrayList<>();
        lineage.lock();
        if (!ledger.isEmpty()) {
            // ADR-0008 §3: the migration only runs into an empty ledger, so a second import is blocked as a whole
            problems.add(ImportProblem.general(
                    Type.LEDGER_NOT_EMPTY,
                    "the ledger already has data; the migration only runs into an empty ledger (reset it first)"));
            return preview(plan, Map.of(), problems);
        }
        Map<String, Long> accountIds = new LinkedHashMap<>();
        try {
            createAccounts(plan.file().accounts(), accountIds);
            Map<CategoryPath, Long> categoryIds = createCategories(plan.file().categories());
            for (PlannedBooking planned : plan.bookings()) {
                book(planned, accountIds, categoryIds, problems);
            }
            archiveCategories(plan.file().categories(), categoryIds);
            for (IgnoredLine line : plan.ignored()) {
                lineage.rejected(line.lineNo(), line.raw(), "ignored: " + line.reason());
            }
            closeAccounts(plan.file().accounts(), accountIds, problems);
            if (problems.isEmpty() && lineage.count() != plan.dataLines()) {
                problems.add(ImportProblem.general(
                        Type.DATABASE,
                        "internal: lineage has " + lineage.count() + " rows for " + plan.dataLines() + " lines"));
            }
        } catch (DataAccessException e) {
            problems.add(ImportProblem.general(Type.DATABASE, "database error: " + rootMessage(e)));
            return preview(plan, Map.of(), problems);
        }
        return preview(plan, accountIds, problems);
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
            PlannedBooking planned,
            Map<String, Long> accountIds,
            Map<CategoryPath, Long> categoryIds,
            List<ImportProblem> problems) {
        int lineNo = planned.sources().getFirst().lineNo();
        try {
            savepoint.executeWithoutResult(status -> {
                long id = bookings.create(toBooking(planned, accountIds, categoryIds), null);
                for (SourceRow source : planned.sources()) {
                    lineage.imported(source.lineNo(), source.raw(), id);
                }
            });
        } catch (LedgerRuleViolation e) {
            problems.add(new ImportProblem(Type.LEDGER_RULE, lineNo, e.getMessage()));
        }
    }

    private static Booking toBooking(
            PlannedBooking p, Map<String, Long> accountIds, Map<CategoryPath, Long> categoryIds) {
        long account = accountIds.get(p.account());
        return switch (p.kind()) {
            case INCOME ->
                Booking.income(p.date(), p.amount(), account, categoryIds.get(p.category()), p.note(), p.description());
            case EXPENSE ->
                Booking.expense(
                        p.date(), p.amount(), account, categoryIds.get(p.category()), p.note(), p.description());
            case TRANSFER ->
                Booking.transfer(
                        p.date(), p.amount(), account, accountIds.get(p.toAccount()), p.note(), p.description());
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

    private Preview preview(MigrationPlan plan, Map<String, Long> accountIds, List<ImportProblem> problems) {
        List<AccountPreview> rows = new ArrayList<>();
        if (problems.stream().noneMatch(p -> p.type() == Type.DATABASE || p.type() == Type.LEDGER_NOT_EMPTY)) {
            for (AccountDef def : plan.file().accounts()) {
                long id = accountIds.get(def.name());
                Money balance = bookings.balance(id, END_OF_TIME);
                Money atClose = def.closedOn() == null ? null : bookings.balance(id, def.closedOn());
                rows.add(new AccountPreview(def.name(), balance, def.closedOn(), atClose));
            }
        }
        return new Preview(
                plan.dataLines(),
                plan.count(BookingKind.INCOME),
                plan.count(BookingKind.EXPENSE),
                plan.count(BookingKind.TRANSFER),
                plan.count(BookingKind.CORRECTION),
                plan.ignored().size(),
                rows,
                problems,
                "");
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
