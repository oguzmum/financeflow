package financeflow.migration.moneymanager;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.SourceProblem;
import financeflow.migration.domain.SourceReadResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Parses the real Money Manager export (WP-22 DoD). Local only, never in CI: runs only when {@code MM_EXPORT} points
 * to the file.
 *
 * <pre>MM_EXPORT=/path/to/CASHBOOK_….csv ./mvnw test -Dtest=RealExportCheckTest -Djooq.codegen.skip=true</pre>
 *
 * <p>Prints only counts, line numbers and reasons, never the content of a line (personal data, CSV spec Q-2).
 */
@EnabledIfEnvironmentVariable(named = "MM_EXPORT", matches = ".+")
class RealExportCheckTest {

    @Test
    void realExportParsesWithoutProblems() throws IOException {
        Path file = Path.of(System.getenv("MM_EXPORT"));

        SourceReadResult result = new MoneyManagerCsvReader().read(Files.readAllBytes(file));

        System.out.printf(
                "Real export: %d data lines, %d parsed, %d problems%n",
                result.dataLines(), result.rows().size(), result.problems().size());
        result.problems().forEach(problem -> System.out.printf("  line %d: %s%n", problem.lineNo(), reasons(problem)));

        assertThat(result.rows().size() + result.problems().size()).isEqualTo(result.dataLines());
        assertThat(result.problems()).isEmpty();
    }

    private static String reasons(SourceProblem problem) {
        return problem.reasons().stream().collect(Collectors.joining("; "));
    }
}
