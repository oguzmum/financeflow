package financeflow.migration.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Checks a structurally parsed migration file against the rules of the target ledger (ADR-0003, ADR-0004, er-mvp.md),
 * so the import fails at step 2 with a clear message instead of at the database with a constraint name. Collects every
 * problem instead of stopping at the first one.
 */
public final class MigrationFileValidator {

    static final int NAME_MAX = 60;

    private MigrationFileValidator() {}

    public static List<FileProblem> validate(MigrationFile file) {
        List<FileProblem> problems = new ArrayList<>();
        validateAccounts(file.accounts(), problems);
        Set<CategoryPath> targets = validateCategories(file.categories(), problems);
        validateMappings(file.mappings(), targets, problems);
        validateIgnore(file.ignore(), problems);
        return problems;
    }

    // --- accounts (ADR-0003, er-mvp.md A1-A6) ------------------------------------------------------------------------

    private static void validateAccounts(List<AccountDef> accounts, List<FileProblem> problems) {
        Map<String, AccountDef> byName = new HashMap<>();
        Map<String, String> ownerOfSourceName = new HashMap<>();
        for (int i = 0; i < accounts.size(); i++) {
            AccountDef account = accounts.get(i);
            String at = "accounts[" + i + "]";
            checkName(account.name(), at + ".name", false, problems);
            if (byName.putIfAbsent(lower(account.name()), account) != null) {
                problems.add(new FileProblem(at + ".name", "account '" + account.name() + "' is defined twice"));
            }
            if (account.sourceNames().isEmpty()) {
                problems.add(new FileProblem(at + ".source_names", "needs at least one Money Manager account name"));
            }
            for (String sourceName : account.sourceNames()) {
                String owner = ownerOfSourceName.putIfAbsent(sourceName, account.name());
                if (owner != null) {
                    problems.add(new FileProblem(
                            at + ".source_names", "'" + sourceName + "' is already mapped to account '" + owner + "'"));
                }
            }
        }
        for (int i = 0; i < accounts.size(); i++) {
            AccountDef account = accounts.get(i);
            if (account.parent() == null) {
                continue;
            }
            String at = "accounts[" + i + "].parent";
            AccountDef parent = byName.get(lower(account.parent()));
            if (parent == null) {
                problems.add(new FileProblem(at, "parent account '" + account.parent() + "' doesn't exist"));
            } else if (parent.parent() != null) {
                problems.add(new FileProblem(
                        at, "'" + parent.name() + "' is itself a sub-account; only one level is allowed"));
            } else if (parent.scope() != account.scope()) {
                problems.add(
                        new FileProblem(at, "a sub-account must have its parent's scope (" + parent.scope() + ")"));
            } else if (parent.closedOn() != null && account.closedOn() == null) {
                problems.add(
                        new FileProblem(at, "parent '" + parent.name() + "' is closed, so this account must be too"));
            }
        }
    }

    // --- categories (ADR-0004, er-mvp.md C1-C4) ----------------------------------------------------------------------

    /** @return every valid target path (main and sub) */
    private static Set<CategoryPath> validateCategories(List<CategoryDef> categories, List<FileProblem> problems) {
        Set<CategoryPath> targets = new HashSet<>();
        Map<CategoryKind, Set<String>> mainNames = new HashMap<>();
        Map<CategoryKind, Integer> indexPerKind = new HashMap<>(); // the file has one list per kind
        for (CategoryDef category : categories) {
            int i = indexPerKind.merge(category.kind(), 1, Integer::sum) - 1;
            String at = "categories." + category.kind().name().toLowerCase(Locale.ROOT) + "[" + i + "]";
            checkName(category.name(), at + ".name", true, problems);
            if (!mainNames
                    .computeIfAbsent(category.kind(), k -> new HashSet<>())
                    .add(lower(category.name()))) {
                problems.add(new FileProblem(at + ".name", "category '" + category.name() + "' is defined twice"));
            }
            if (category.kind() == CategoryKind.EXPENSE && category.costType() == null) {
                problems.add(new FileProblem(at + ".cost_type", "required for expense categories (fixed or variable)"));
            }
            if (category.kind() == CategoryKind.INCOME && category.costType() != null) {
                problems.add(new FileProblem(at + ".cost_type", "only expense categories have a cost type"));
            }
            targets.add(new CategoryPath(category.kind(), category.name(), null));

            Set<String> subNames = new HashSet<>();
            for (int j = 0; j < category.subcategories().size(); j++) {
                SubcategoryDef sub = category.subcategories().get(j);
                String subAt = at + ".subcategories[" + j + "]";
                checkName(sub.name(), subAt, true, problems);
                if (!subNames.add(lower(sub.name()))) {
                    problems.add(new FileProblem(subAt, "subcategory '" + sub.name() + "' is defined twice"));
                }
                targets.add(new CategoryPath(category.kind(), category.name(), sub.name()));
            }
        }
        return targets;
    }

    // --- mappings ----------------------------------------------------------------------------------------------------

    private static void validateMappings(
            List<MappingRule> mappings, Set<CategoryPath> targets, List<FileProblem> problems) {
        Set<SourceKey> seen = new HashSet<>();
        for (int i = 0; i < mappings.size(); i++) {
            MappingRule mapping = mappings.get(i);
            String at = "mappings[" + i + "]";
            SourceKey source = mapping.source();
            if (source.type() != SourceType.EXPENSE && source.type() != SourceType.INCOME) {
                problems.add(
                        new FileProblem(at + ".source.type", "only 'Exp.' and 'Income' rows have categories to map"));
                continue; // the target can't be checked against a kind that has no categories
            }
            if (!seen.add(source)) {
                problems.add(new FileProblem(at + ".source", "this source combination is mapped twice"));
            }
            CategoryKind expected = source.type() == SourceType.INCOME ? CategoryKind.INCOME : CategoryKind.EXPENSE;
            if (mapping.target().kind() != expected) {
                problems.add(new FileProblem(
                        at + ".target",
                        "'" + source.type().label() + "' rows must map to " + expected.pathPrefix() + "/…"));
            } else if (!targets.contains(mapping.target())) {
                // e.g. a category renamed in the tree, but not in its mappings
                problems.add(new FileProblem(
                        at + ".target", "category '" + mapping.target() + "' doesn't exist in the category tree"));
            }
        }
    }

    // --- ignore ------------------------------------------------------------------------------------------------------

    private static void validateIgnore(List<IgnoreRule> ignore, List<FileProblem> problems) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < ignore.size(); i++) {
            IgnoreRule rule = ignore.get(i);
            if (rule.reason() == null || rule.reason().isBlank()) {
                problems.add(new FileProblem("ignore[" + i + "].reason", "every ignored line needs a reason (QA-2)"));
            }
            if (!seen.add(rule.raw())) {
                problems.add(new FileProblem("ignore[" + i + "].raw", "this line is ignored twice"));
            }
        }
    }

    /** @param inPath category names appear in name paths, so they can't contain the separator */
    private static void checkName(String name, String at, boolean inPath, List<FileProblem> problems) {
        if (name == null || name.isEmpty() || name.length() > NAME_MAX) {
            problems.add(new FileProblem(at, "name must be 1-" + NAME_MAX + " characters"));
        } else if (inPath && name.contains(CategoryPath.SEPARATOR)) {
            problems.add(new FileProblem(at, "name must not contain '" + CategoryPath.SEPARATOR + "'"));
        }
    }

    private static String lower(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}
