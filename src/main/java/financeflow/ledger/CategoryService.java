package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_INVALID;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_IN_USE;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NOT_FOUND;

import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.CostType;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewCategory;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases for categories (ADR-0004, FR-X-3). The database enforces hierarchy, kind and cost-type rules too (C1-C5);
 * they are checked here first so a violation is a clear message instead of a constraint error.
 *
 * <p>Extra rules from the migration file's validation, kept for the app: names don't contain {@code /} (the name-path
 * separator, ADR-0004 rule 14) and are unique among siblings, ignoring case.
 */
@Service
@Transactional
public class CategoryService {

    private static final String SEPARATOR = "/";

    private final MasterDataRepository masterData;

    CategoryService(MasterDataRepository masterData) {
        this.masterData = masterData;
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

    /** Deletes a category without bookings or subcategories (ADR-0004 rule 10); otherwise archive it. */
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

    private static LedgerRuleViolation invalid(String message) {
        return new LedgerRuleViolation(CATEGORY_INVALID, message);
    }
}
