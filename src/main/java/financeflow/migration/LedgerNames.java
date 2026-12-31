package financeflow.migration;

import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.migration.domain.CategoryKind;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The ledger's accounts and categories by id and by name, as the planner speaks names and the ledger ids. Account names
 * and category name paths are unique (ADR-0003, ADR-0004 rule 14).
 */
final class LedgerNames {

    private final Map<Long, AccountDetails> accountsById = new HashMap<>();
    private final Map<String, Long> accountIdsByName = new HashMap<>();
    private final Map<Long, CategoryDetails> categoriesById = new HashMap<>();
    private final Map<Long, CategoryPath> pathsById = new HashMap<>();
    private final Map<CategoryPath, Long> categoryIdsByPath = new HashMap<>();

    LedgerNames(List<AccountDetails> accounts, List<CategoryDetails> categories) {
        for (AccountDetails a : accounts) {
            accountsById.put(a.id(), a);
            accountIdsByName.put(a.name(), a.id());
        }
        categories.forEach(c -> categoriesById.put(c.id(), c));
        for (CategoryDetails c : categories) {
            CategoryKind kind = CategoryKind.valueOf(c.kind().name());
            CategoryPath path = c.isMain()
                    ? new CategoryPath(kind, c.name(), null)
                    : new CategoryPath(kind, categoriesById.get(c.parentId()).name(), c.name());
            pathsById.put(c.id(), path);
            categoryIdsByPath.put(path, c.id());
        }
    }

    AccountDetails account(long id) {
        return accountsById.get(id);
    }

    Long accountId(String name) {
        return accountIdsByName.get(name);
    }

    CategoryDetails category(long id) {
        return categoriesById.get(id);
    }

    CategoryPath path(long categoryId) {
        return pathsById.get(categoryId);
    }

    Long categoryId(CategoryPath path) {
        return categoryIdsByPath.get(path);
    }

    /** The account with this name, ignoring case, for a Money Manager name nobody has mapped yet. */
    Optional<Long> matchAccount(String sourceName) {
        return accountsById.values().stream()
                .filter(a -> same(a.name(), sourceName))
                .map(AccountDetails::id)
                .findFirst(); // account names are unique ignoring case
    }

    /**
     * The active category that is called the same as a Money Manager combination: same kind, same main category, same
     * subcategory (or none on both sides), ignoring case. Never a guess from a part of the name.
     */
    Optional<Long> matchCategory(SourceKey source) {
        CategoryKind kind = source.type() == SourceType.INCOME ? CategoryKind.INCOME : CategoryKind.EXPENSE;
        return pathsById.entrySet().stream()
                .filter(e -> e.getValue().kind() == kind
                        && same(e.getValue().main(), source.category())
                        && same(e.getValue().subcategory(), source.subcategory()))
                .map(Map.Entry::getKey)
                .filter(id -> !isArchived(id))
                .findFirst(); // sibling names are unique ignoring case
    }

    private static boolean same(String a, String b) {
        return a == null || b == null ? a == b : a.strip().equalsIgnoreCase(b.strip());
    }

    /** Archived itself or through its main category (ADR-0004 rule 9). */
    boolean isArchived(long categoryId) {
        CategoryDetails c = categoriesById.get(categoryId);
        return c.archived() || (!c.isMain() && categoriesById.get(c.parentId()).archived());
    }
}
