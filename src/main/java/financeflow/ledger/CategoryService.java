package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_CHANGED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_INVALID;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_IN_USE;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NAME_CLASH;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NOT_FOUND;

import financeflow.ledger.RestructurePreview.Named;
import financeflow.ledger.RestructurePreview.SubcategoryChange;
import financeflow.ledger.domain.BookingRepository;
import financeflow.ledger.domain.BookingStats;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.CostType;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewCategory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases for categories (ADR-0004, FR-X-3). The database enforces hierarchy, kind and cost-type rules too (C1-C5);
 * they are checked here first so a violation is a clear message instead of a constraint error.
 *
 * <p>Extra rules from the migration file's validation, kept for the app: names don't contain {@code /} (the name-path
 * separator, ADR-0004 rule 14) and are unique among siblings, ignoring case.
 *
 * <p>Restructuring (WP-45): merge and move, each in one transaction with a dry run that returns the same preview.
 * References from outside the ledger (standing orders, financings, the wishlist) are reached through the outbound
 * port {@link CategoryReferences}, which {@code planning} implements.
 */
@Service
@Transactional
public class CategoryService {

    private static final String SEPARATOR = "/";

    private final MasterDataRepository masterData;
    private final BookingRepository bookings;
    // Lazy: the implementation (planning) itself depends on this service
    private final ObjectProvider<CategoryReferences> references;

    CategoryService(
            MasterDataRepository masterData,
            BookingRepository bookings,
            ObjectProvider<CategoryReferences> references) {
        this.masterData = masterData;
        this.bookings = bookings;
        this.references = references;
    }

    public long create(NewCategory category) {
        checkName(category.name());
        if (category.parentId() != null) {
            CategoryDetails parent = details(category.parentId());
            if (!parent.isMain()) {
                throw invalid("„" + parent.name()
                        + "“ ist selbst eine Unterkategorie. Es gibt nur eine Ebene Unterkategorien.");
            }
            if (parent.kind() != category.kind()) {
                throw invalid("Eine Unterkategorie hat dieselbe Art wie ihre Hauptkategorie.");
            }
            if (category.costType() != null) {
                throw invalid("Nur Hauptkategorien haben eine Kostenart.");
            }
        } else {
            checkCostType(category.kind(), category.costType());
        }
        checkNameIsFree(category.name(), category.kind(), category.parentId(), null);
        return masterData.insertCategory(category);
    }

    /**
     * Changes name, cost type or archived flag; {@code null} keeps the current value. A rename keeps all history
     * (bookings reference IDs).
     */
    public void update(long categoryId, String name, CostType costType, Boolean archived) {
        CategoryDetails category = details(categoryId);
        if (name != null) {
            checkName(name);
            checkNameIsFree(name, category.kind(), category.parentId(), categoryId);
        }
        if (costType != null && !(category.isMain() && category.kind() == CategoryKind.EXPENSE)) {
            throw invalid("Nur Hauptkategorien für Ausgaben haben eine Kostenart.");
        }
        masterData.updateCategory(
                categoryId,
                name != null ? name : category.name(),
                costType != null ? costType : category.costType(),
                archived != null ? archived : category.archived());
    }

    /**
     * Archives a category (FR-CAT-3, ADR-0004 rule 9): no longer offered for new bookings, existing bookings keep it.
     * Subcategories of an archived main category count as archived, whatever their own flag says.
     */
    public void archive(long categoryId) {
        if (!masterData.setArchived(categoryId, true)) {
            throw new LedgerRuleViolation(CATEGORY_NOT_FOUND, "Die Kategorie " + categoryId + " gibt es nicht.");
        }
    }

    /**
     * Deletes a category without bookings, subcategories, standing orders or financings (ADR-0004 rule 10); otherwise
     * archive it.
     */
    public void delete(long categoryId) {
        CategoryDetails category = details(categoryId);
        if (masterData.hasSubcategories(categoryId)) {
            throw new LedgerRuleViolation(
                    CATEGORY_IN_USE,
                    "Die Kategorie „" + category.name() + "“ hat Unterkategorien und lässt sich nicht löschen.");
        }
        if (masterData.categoryHasBookings(categoryId)) {
            throw new LedgerRuleViolation(
                    CATEGORY_IN_USE,
                    "Die Kategorie „" + category.name()
                            + "“ hat Buchungen und lässt sich nicht löschen. Archiviere sie stattdessen.");
        }
        CategoryReferences.Usage usage = usage(List.of(categoryId));
        if (!usage.isEmpty()) {
            throw new LedgerRuleViolation(
                    CATEGORY_IN_USE,
                    "Die Kategorie „" + category.name() + "“ wird noch von " + describe(usage)
                            + " verwendet und lässt sich nicht löschen. Archiviere sie stattdessen.");
        }
        masterData.deleteCategory(categoryId);
    }

    @Transactional(readOnly = true)
    public CategoryDetails get(long categoryId) {
        return details(categoryId);
    }

    /** All categories of both kinds, archived ones included, in creation order. */
    @Transactional(readOnly = true)
    public List<CategoryDetails> list() {
        return masterData.categories();
    }

    // --- restructuring (WP-45, ADR-0004 rules 6-8) -------------------------------------------------------------------

    /**
     * Merges {@code sourceId} into {@code targetId} (ADR-0004 rule 7): re-points the bookings, standing orders,
     * financings and the wishlist's planned category, then deletes the empty source. Main → main takes the source's
     * subcategories along; one whose name already exists under the target is merged into that one. History follows
     * the current tree (SCD type 1): only the grand totals per year and kind are stable.
     *
     * @param dryRun only compute the preview, change nothing
     * @param expected the preview's counts the user confirmed, or {@code null} to skip the guard
     * @return the preview, the same for the dry run and the real call
     * @throws LedgerRuleViolation {@code CATEGORY_CHANGED} if {@code expected} no longer matches
     */
    public RestructurePreview merge(long sourceId, long targetId, boolean dryRun, RestructureGuard expected) {
        CategoryTree tree = new CategoryTree(masterData.categories());
        CategoryDetails source = tree.get(sourceId);
        CategoryDetails target = tree.get(targetId);
        if (sourceId == targetId) {
            throw invalid("Eine Kategorie lässt sich nicht mit sich selbst zusammenführen.");
        }
        tree.checkTarget(source, target);
        if (Long.valueOf(sourceId).equals(target.parentId())) {
            throw invalid("„" + target.name() + "“ ist eine Unterkategorie von „" + source.name()
                    + "“. Wähle ein Ziel außerhalb der Kategorie.");
        }
        List<CategoryDetails> subs = source.isMain() ? tree.subsOf(source) : List.of();
        if (!subs.isEmpty() && !target.isMain()) {
            throw invalid("„" + source.name() + "“ hat Unterkategorien und lässt sich nicht in eine Unterkategorie "
                    + "zusammenführen (es gibt nur zwei Ebenen). Führe zuerst die Unterkategorien zusammen.");
        }

        // Which subcategory goes where: a same-name one under the target is merged, every other one moves along
        List<SubcategoryChange> changes = new ArrayList<>();
        List<CategoryDetails> moves = new ArrayList<>();
        List<long[]> merges = new ArrayList<>();
        for (CategoryDetails sub : subs) {
            var twin = tree.subNamed(target, sub.name());
            if (twin.isPresent()) {
                changes.add(new SubcategoryChange(sub.name(), twin.get().name(), true));
                merges.add(new long[] {sub.id(), twin.get().id()});
            } else {
                changes.add(new SubcategoryChange(sub.name(), sub.name(), false));
                moves.add(sub);
            }
        }
        List<Long> affected = new ArrayList<>(List.of(sourceId));
        subs.forEach(sub -> affected.add(sub.id()));
        List<Long> repointed = new ArrayList<>(List.of(sourceId));
        merges.forEach(pair -> repointed.add(pair[0]));

        BookingStats stats = bookings.statsByCategories(affected);
        CategoryReferences.Usage usage = usage(repointed);
        RestructurePreview preview = new RestructurePreview(
                new Named(source.id(), tree.path(source)),
                new Named(target.id(), tree.path(target)),
                stats,
                usage.standingOrders(),
                usage.financings(),
                changes,
                tree.costTypeChange(source, target, stats.count()),
                tree.shiftingMains(source, target, stats.count()),
                true);
        if (dryRun) {
            return preview;
        }
        guard(preview, expected);

        for (long[] pair : merges) {
            repoint(pair[0], pair[1]);
            masterData.deleteCategory(pair[0]);
        }
        for (CategoryDetails sub : moves) {
            // A subcategory archived through its old main category stays archived under the new one
            masterData.moveCategory(sub.id(), targetId, sub.archived() || source.archived());
        }
        repoint(sourceId, targetId);
        masterData.deleteCategory(sourceId);
        return preview;
    }

    /**
     * Moves a subcategory to another main category of the same kind (ADR-0004 rule 6): changes its parent, nothing
     * else. Its bookings, standing orders and financings follow it; the cost type is the new main category's.
     *
     * @see #merge for {@code dryRun}, {@code expected} and the return value
     */
    public RestructurePreview move(long categoryId, long parentId, boolean dryRun, RestructureGuard expected) {
        CategoryTree tree = new CategoryTree(masterData.categories());
        CategoryDetails category = tree.get(categoryId);
        CategoryDetails parent = tree.get(parentId);
        if (category.isMain()) {
            throw invalid("Nur Unterkategorien lassen sich verschieben. Hauptkategorien lassen sich zusammenführen.");
        }
        if (!parent.isMain()) {
            throw invalid(
                    "„" + parent.name() + "“ ist selbst eine Unterkategorie. Es gibt nur eine Ebene Unterkategorien.");
        }
        tree.checkTarget(category, parent);
        if (parentId == category.parentId()) {
            throw invalid("„" + category.name() + "“ liegt schon unter „" + parent.name() + "“.");
        }
        var twin = tree.subNamed(parent, category.name());
        if (twin.isPresent()) {
            throw new LedgerRuleViolation(
                    CATEGORY_NAME_CLASH,
                    "Unter „" + parent.name() + "“ gibt es schon „" + twin.get().name()
                            + "“. Stattdessen zusammenführen?");
        }

        BookingStats stats = bookings.statsByCategories(List.of(categoryId));
        CategoryReferences.Usage usage = usage(List.of(categoryId));
        CategoryDetails oldMain = tree.mainOf(category);
        RestructurePreview preview = new RestructurePreview(
                new Named(category.id(), tree.path(category)),
                new Named(parent.id(), parent.name()),
                stats,
                usage.standingOrders(),
                usage.financings(),
                List.of(),
                tree.costTypeChange(category, parent, stats.count()),
                tree.shiftingMains(category, parent, stats.count()),
                false);
        if (dryRun) {
            return preview;
        }
        guard(preview, expected);
        // A subcategory archived through its old main category stays archived under the new one
        masterData.moveCategory(categoryId, parentId, category.archived() || oldMain.archived());
        return preview;
    }

    private void repoint(long fromId, long toId) {
        bookings.repointCategory(fromId, toId);
        references.orderedStream().forEach(r -> r.repoint(fromId, toId));
    }

    private CategoryReferences.Usage usage(Collection<Long> categoryIds) {
        return references
                .orderedStream()
                .map(r -> r.usage(categoryIds))
                .reduce(CategoryReferences.Usage.NONE, CategoryReferences.Usage::plus);
    }

    static void guard(RestructurePreview preview, RestructureGuard expected) {
        if (expected != null && !preview.matches(expected)) {
            throw changed();
        }
    }

    static LedgerRuleViolation changed() {
        return new LedgerRuleViolation(
                CATEGORY_CHANGED,
                "Die Daten haben sich seit der Vorschau geändert. Bitte die Vorschau neu laden und noch einmal "
                        + "bestätigen.");
    }

    private static String describe(CategoryReferences.Usage usage) {
        List<String> parts = new ArrayList<>();
        if (usage.standingOrders() > 0) {
            parts.add(usage.standingOrders() == 1 ? "1 Dauerauftrag" : usage.standingOrders() + " Daueraufträgen");
        }
        if (usage.financings() > 0) {
            parts.add(usage.financings() == 1 ? "1 Finanzierung" : usage.financings() + " Finanzierungen");
        }
        return String.join(" und ", parts);
    }

    // --- rules -------------------------------------------------------------------------------------------------------

    private CategoryDetails details(long categoryId) {
        return masterData
                .category(categoryId)
                .orElseThrow(() ->
                        new LedgerRuleViolation(CATEGORY_NOT_FOUND, "Die Kategorie " + categoryId + " gibt es nicht."));
    }

    private static void checkCostType(CategoryKind kind, CostType costType) {
        if (kind == CategoryKind.EXPENSE && costType == null) {
            throw invalid("Eine Hauptkategorie für Ausgaben braucht eine Kostenart (fix oder variabel).");
        }
        if (kind == CategoryKind.INCOME && costType != null) {
            throw invalid("Einnahmenkategorien haben keine Kostenart.");
        }
    }

    private static void checkName(String name) {
        if (name.contains(SEPARATOR)) {
            throw invalid("Ein Kategoriename darf kein „" + SEPARATOR + "“ enthalten.");
        }
    }

    private void checkNameIsFree(String name, CategoryKind kind, Long parentId, Long ownId) {
        String lower = name.strip().toLowerCase(Locale.ROOT);
        boolean taken = masterData.categories().stream()
                .anyMatch(c -> c.kind() == kind
                        && Objects.equals(c.parentId(), parentId)
                        && !Long.valueOf(c.id()).equals(ownId)
                        && c.name().strip().toLowerCase(Locale.ROOT).equals(lower));
        if (taken) {
            throw invalid("Eine Kategorie namens „" + name + "“ gibt es hier schon.");
        }
    }

    static LedgerRuleViolation invalid(String message) {
        return new LedgerRuleViolation(CATEGORY_INVALID, message);
    }
}
