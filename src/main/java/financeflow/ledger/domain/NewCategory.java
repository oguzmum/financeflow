package financeflow.ledger.domain;

/**
 * A category to create (ADR-0004).
 *
 * @param parentId the main category's id for a subcategory, or {@code null}; a subcategory has its parent's kind
 * @param costType required on expense main categories, {@code null} otherwise
 */
public record NewCategory(String name, CategoryKind kind, Long parentId, CostType costType, boolean archived) {}
