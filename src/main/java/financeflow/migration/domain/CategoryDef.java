package financeflow.migration.domain;

import java.util.List;

/**
 * A main category of the target tree, with its subcategories (ADR-0004, one level only).
 *
 * @param costType required for expense main categories, {@code null} for income
 */
public record CategoryDef(
        CategoryKind kind, String name, CostType costType, boolean archived, List<SubcategoryDef> subcategories) {

    public CategoryDef {
        subcategories = List.copyOf(subcategories);
    }
}
