package financeflow.ledger.domain;

/**
 * A category as stored, for the master-data use cases.
 *
 * @param parentId {@code null} for a main category
 * @param costType only on expense main categories
 * @param archived the category's own flag; a subcategory of an archived main category counts as archived too
 */
public record CategoryDetails(
        long id, String name, CategoryKind kind, Long parentId, CostType costType, boolean archived) {

    public boolean isMain() {
        return parentId == null;
    }
}
