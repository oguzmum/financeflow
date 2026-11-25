package financeflow.planning.domain;

import java.util.List;
import java.util.Set;

/** Port for the savings plan's ETF list. Implemented with jOOQ in the adapter. */
public interface SavingsPlanRepository {

    /** All ETFs in {@code position} order. */
    List<SavingsPlanEtf> findAll();

    /** Ids of the stored ETFs. */
    Set<Long> ids();

    /**
     * Makes the stored list equal to {@code etfs}, in the caller's transaction: ETFs with an id are updated, those
     * without are inserted, stored ones missing from the list are deleted. Positions follow the list order.
     */
    void replaceAll(List<SavingsPlanEtf> etfs);
}
