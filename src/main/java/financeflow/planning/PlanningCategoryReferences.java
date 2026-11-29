package financeflow.planning;

import financeflow.ledger.CategoryReferences;
import financeflow.planning.domain.FinancingRepository;
import financeflow.planning.domain.StandingOrderRepository;
import java.util.Collection;
import org.springframework.stereotype.Component;

/**
 * Planning's side of the ledger's {@link CategoryReferences} port (WP-45): a category merge re-points standing orders,
 * financings and the wishlist's planned category in the ledger's transaction. Their next run books on the target.
 * Dependency direction as in ADR-0005: planning → ledger only.
 */
@Component
class PlanningCategoryReferences implements CategoryReferences {

    private final StandingOrderRepository standingOrders;
    private final FinancingRepository financings;
    private final WishlistService wishlist;

    PlanningCategoryReferences(
            StandingOrderRepository standingOrders, FinancingRepository financings, WishlistService wishlist) {
        this.standingOrders = standingOrders;
        this.financings = financings;
        this.wishlist = wishlist;
    }

    @Override
    public Usage usage(Collection<Long> categoryIds) {
        return new Usage(standingOrders.countByCategories(categoryIds), financings.countByCategories(categoryIds));
    }

    @Override
    public void repoint(long fromCategoryId, long toCategoryId) {
        standingOrders.repointCategory(fromCategoryId, toCategoryId);
        financings.repointCategory(fromCategoryId, toCategoryId);
        wishlist.repointPlannedCategory(fromCategoryId, toCategoryId);
    }
}
