package financeflow.migration.domain;

import java.util.List;

/**
 * A read migration file: either usable ({@link #file()} set, no problems) or rejected with every problem found.
 *
 * @param file {@code null} if there are problems
 */
public record MigrationFileResult(MigrationFile file, List<FileProblem> problems) {

    public MigrationFileResult {
        problems = List.copyOf(problems);
        if (problems.isEmpty() == (file == null)) {
            throw new IllegalArgumentException("a result has either a file or problems");
        }
    }

    public boolean isValid() {
        return file != null;
    }
}
