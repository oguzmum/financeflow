package financeflow.migration;

import financeflow.migration.domain.ImportProblem;
import java.util.List;

/**
 * What the migration would do (ADR-0008 §4): counts, balance per account, all problems. Confirm is only possible
 * without problems.
 *
 * <p>Count check (S-2.1): {@code dataLines = income + expenses + 2 × transfers + corrections + ignored} (+ lines with
 * problems while there are problems).
 *
 * @param unmappedYaml paste-ready snippets for the migration file, empty if nothing is unmapped
 */
public record Preview(
        int dataLines,
        long income,
        long expenses,
        long transfers,
        long corrections,
        int ignored,
        List<AccountPreview> accounts,
        List<ImportProblem> problems,
        String unmappedYaml) {

    public Preview {
        accounts = List.copyOf(accounts);
        problems = List.copyOf(problems);
    }

    public boolean hasProblems() {
        return !problems.isEmpty();
    }
}
