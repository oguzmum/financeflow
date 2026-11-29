package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_ARCHIVED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_KIND_MISMATCH;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NOT_FOUND;

import financeflow.ledger.RestructurePreview.CostTypeChange;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.LedgerRuleViolation;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A snapshot of both category trees with the lookups the restructuring previews need (WP-45). */
final class CategoryTree {

    private final List<CategoryDetails> all;
    private final Map<Long, CategoryDetails> byId;

    CategoryTree(List<CategoryDetails> all) {
        this.all = all;
        this.byId = all.stream().collect(Collectors.toMap(CategoryDetails::id, Function.identity()));
    }

    CategoryDetails get(long id) {
        CategoryDetails category = byId.get(id);
        if (category == null) {
            throw new LedgerRuleViolation(CATEGORY_NOT_FOUND, "Die Kategorie " + id + " gibt es nicht.");
        }
        return category;
    }

    /** The category itself if it is a main category, else its parent. */
    CategoryDetails mainOf(CategoryDetails category) {
        return category.isMain() ? category : get(category.parentId());
    }

    List<CategoryDetails> subsOf(CategoryDetails main) {
        return all.stream()
                .filter(c -> Long.valueOf(main.id()).equals(c.parentId()))
                .toList();
    }

    /** A subcategory of {@code main} with this name, ignoring case (the sibling-name rule). */
    Optional<CategoryDetails> subNamed(CategoryDetails main, String name) {
        String lower = lower(name);
        return subsOf(main).stream().filter(c -> lower(c.name()).equals(lower)).findFirst();
    }

    /** Own flag, or archived through the main category (ADR-0004 rule 9). */
    boolean isArchived(CategoryDetails category) {
        return category.archived() || mainOf(category).archived();
    }

    /** "Name" of a main category, "Main › Sub" of a subcategory. */
    String path(CategoryDetails category) {
        return category.isMain() ? category.name() : mainOf(category).name() + " › " + category.name();
    }

    /** Common rules of every restructuring: same kind, active target. */
    void checkTarget(CategoryDetails source, CategoryDetails target) {
        if (source.kind() != target.kind()) {
            throw new LedgerRuleViolation(
                    CATEGORY_KIND_MISMATCH,
                    "„" + target.name() + "“ ist eine " + GermanText.category(target.kind()) + ", „" + source.name()
                            + "“ eine " + GermanText.category(source.kind())
                            + ". Einnahmen und Ausgaben bleiben getrennt.");
        }
        if (isArchived(target)) {
            throw new LedgerRuleViolation(
                    CATEGORY_ARCHIVED,
                    "Die Kategorie „" + path(target) + "“ ist archiviert. Das Ziel muss eine aktive Kategorie sein.");
        }
    }

    /** Bookings under {@code from}'s main category now count under {@code to}'s: does their cost type change? */
    CostTypeChange costTypeChange(CategoryDetails from, CategoryDetails to, int bookings) {
        var before = mainOf(from).costType();
        var after = mainOf(to).costType();
        if (bookings == 0 || before == null || after == null || before == after) {
            return null;
        }
        return new CostTypeChange(bookings, before, after);
    }

    /** The main categories whose totals change when bookings move from {@code from}'s main to {@code to}'s. */
    List<String> shiftingMains(CategoryDetails from, CategoryDetails to, int bookings) {
        CategoryDetails before = mainOf(from);
        CategoryDetails after = mainOf(to);
        if (bookings == 0 || before.id() == after.id()) {
            return List.of();
        }
        return List.of(before.name(), after.name());
    }

    private static String lower(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }
}
