package financeflow.migration.domain;

import java.util.List;

/**
 * Everything read from one source file. Bad lines don't abort the read: they end up in {@link #problems()}, so the
 * preview can list all of them at once (error accumulation, ADR-0008 §4).
 *
 * <p>Invariant (QA-2, S-2.1): every data line is in exactly one of the two lists, unless a whole-file problem made the
 * lines unreadable.
 */
public record SourceReadResult(List<SourceRow> rows, List<SourceProblem> problems, int dataLines) {

    public SourceReadResult {
        rows = List.copyOf(rows);
        problems = List.copyOf(problems);
    }

    public boolean hasProblems() {
        return !problems.isEmpty();
    }
}
