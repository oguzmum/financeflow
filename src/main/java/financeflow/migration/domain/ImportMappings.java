package financeflow.migration.domain;

import java.util.List;
import java.util.Map;

/**
 * Port for the mappings stored after the first import (ADR-0013 §6): Money Manager names → FinanceFlow ids, and the
 * ignore list.
 */
public interface ImportMappings {

    Map<String, Long> accounts();

    Map<SourceKey, Long> categories();

    List<IgnoreRule> ignoreRules();

    /** Inserts or replaces. */
    void saveAccount(String sourceName, long accountId);

    /** Inserts or replaces. Only income and expense combinations have a category. */
    void saveCategory(SourceKey source, long categoryId);

    /** Inserts; an existing line keeps its reason. */
    void saveIgnoreRule(IgnoreRule rule);
}
