package financeflow.migration.domain;

import java.util.List;

/**
 * A line (or the whole file) that couldn't be parsed, with every reason found, not just the first.
 *
 * @param lineNo physical line in the file; {@link #WHOLE_FILE} if the file as a whole is unusable
 * @param raw the line as exported, or {@code null} for whole-file problems
 */
public record SourceProblem(int lineNo, String raw, List<String> reasons) {

    public static final int WHOLE_FILE = 0;

    public SourceProblem {
        reasons = List.copyOf(reasons);
    }

    public boolean isWholeFile() {
        return lineNo == WHOLE_FILE;
    }
}
