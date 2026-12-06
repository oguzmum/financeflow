package financeflow.migration.domain;

import java.util.List;
import java.util.Map;

/**
 * Result of planning: a plan, or all problems found. {@link #unmappedYaml()} holds paste-ready snippets for every
 * unmapped name (empty if none); the row counts per unmapped name are for the wizard's mapping form (ADR-0013 §6).
 *
 * @param plan {@code null} if there are problems
 */
public record PlanResult(
        MigrationPlan plan,
        List<ImportProblem> problems,
        String unmappedYaml,
        Unmapped unmapped,
        Map<String, Integer> unmappedAccountRows,
        Map<SourceKey, Integer> unmappedCategoryRows) {

    public PlanResult {
        problems = List.copyOf(problems);
        unmappedAccountRows = Map.copyOf(unmappedAccountRows);
        unmappedCategoryRows = Map.copyOf(unmappedCategoryRows);
    }

    public boolean isOk() {
        return plan != null;
    }
}
