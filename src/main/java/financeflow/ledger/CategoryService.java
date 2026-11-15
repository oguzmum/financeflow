package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NOT_FOUND;

import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewCategory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases for categories (ADR-0004). Hierarchy, kind and cost-type rules are enforced by the database (C1-C5). */
@Service
@Transactional
public class CategoryService {

    private final MasterDataRepository masterData;

    CategoryService(MasterDataRepository masterData) {
        this.masterData = masterData;
    }

    public long create(NewCategory category) {
        return masterData.insertCategory(category);
    }

    /**
     * Archives a category (FR-CAT-3, ADR-0004 rule 9): no longer offered for new bookings, existing bookings keep it.
     * Subcategories of an archived main category count as archived, whatever their own flag says.
     */
    public void archive(long categoryId) {
        if (!masterData.setArchived(categoryId, true)) {
            throw new LedgerRuleViolation(CATEGORY_NOT_FOUND, "category " + categoryId + " doesn't exist");
        }
    }
}
