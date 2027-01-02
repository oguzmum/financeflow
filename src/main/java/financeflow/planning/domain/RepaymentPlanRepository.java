package financeflow.planning.domain;

import java.util.List;
import java.util.Optional;

/** Port for storing the assumptions and the repayment plans (WP-57). jOOQ adapter. */
public interface RepaymentPlanRepository {

    Optional<RepaymentSettings> settings();

    void saveSettings(RepaymentSettings settings);

    List<RepaymentPlan> findAll();

    Optional<RepaymentPlan> find(long financingId);

    /** Adds the financing's plan or replaces it. */
    void save(RepaymentPlan plan);

    void delete(long financingId);

    /** Where the money for payments in one sum comes from, by financing; those without one are missing. */
    List<RepaymentFunding> fundings();

    /** Replaces all of them. */
    void saveFundings(List<RepaymentFunding> fundings);
}
