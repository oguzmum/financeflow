package financeflow.migration.domain;

import java.util.List;

/**
 * Result of planning: a plan, or all problems found. {@link #unmappedYaml()} holds paste-ready snippets for every
 * unmapped name (empty if none).
 *
 * @param plan {@code null} if there are problems
 */
public record PlanResult(MigrationPlan plan, List<ImportProblem> problems, String unmappedYaml) {

    public PlanResult {
        problems = List.copyOf(problems);
    }

    public boolean isOk() {
        return plan != null;
    }
}
