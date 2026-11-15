package financeflow.migration.mappingfile;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.MigrationFile;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceMapping;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceRecord;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.Unmapped;
import financeflow.migration.moneymanager.MoneyManagerCsv;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Local helper, never in CI: runs the real export through the mapping and writes everything still unmapped as a
 * paste-ready draft, with row counts and date ranges as comments. Prints counts only (personal data, CSV spec Q-2).
 *
 * <pre>
 * MM_EXPORT=/path/to/CASHBOOK_….csv \
 * MM_MIGRATION_FILE=docs/private/migration.yaml \   # optional: only what this file doesn't map yet
 * ./mvnw test -Dtest=MigrationDraftTest -Djooq.codegen.skip=true
 * </pre>
 *
 * <p>Writes {@code docs/private/migration-draft.yaml} (git-ignored). Without {@code MM_MIGRATION_FILE} the draft is a
 * complete starting file: version, all accounts, empty category tree, all mappings.
 */
@EnabledIfEnvironmentVariable(named = "MM_EXPORT", matches = ".+")
class MigrationDraftTest {

    private static final Path DRAFT = Path.of("docs/private/migration-draft.yaml");

    @Test
    void writeDraft() throws IOException {
        Path export = Path.of(System.getenv("MM_EXPORT"));
        SourceReadResult source = MoneyManagerCsv.read(Files.readAllBytes(export));
        assertThat(source.problems()).as("the export must parse cleanly first").isEmpty();

        String migrationFile = System.getenv("MM_MIGRATION_FILE");
        MigrationFile file = migrationFile == null || migrationFile.isBlank()
                ? new MigrationFile(List.of(), List.of(), List.of(), List.of())
                : readFile(Path.of(migrationFile));

        Unmapped unmapped = new SourceMapping(file).unmapped(source.rows());
        String snippet = unmapped.toYaml(accountNotes(source.rows()), categoryNotes(source.rows()));

        StringBuilder draft = new StringBuilder()
                .append("# Draft generated ")
                .append(LocalDate.now())
                .append(" from ")
                .append(export.getFileName())
                .append(" by MigrationDraftTest.\n")
                .append("# Not the migration file itself: copy what you need and replace every TODO.\n");
        if (file.accounts().isEmpty() && file.mappings().isEmpty()) {
            draft.append("version: 1\n\n");
            draft.append(snippet.replace("mappings:\n", categoryTreePlaceholder() + "mappings:\n"));
        } else {
            draft.append(snippet);
        }
        Files.createDirectories(DRAFT.getParent());
        Files.writeString(DRAFT, draft, StandardCharsets.UTF_8);

        long correctionRows = source.rows().stream()
                .filter(row -> row.record().isBalanceCorrection())
                .count();
        System.out.printf(
                "Draft: %d rows, %d unmapped accounts, %d unmapped category combinations,"
                        + " %d balance-correction rows (no mapping needed) -> %s%n",
                source.rows().size(),
                unmapped.accounts().size(),
                unmapped.categories().size(),
                correctionRows,
                DRAFT);
    }

    private static MigrationFile readFile(Path path) throws IOException {
        MigrationFileResult result = new YamlMigrationFileReader().read(Files.readAllBytes(path));
        if (!result.isValid()) {
            // locations and messages only refer to the file's structure; still printed as count + locations
            result.problems().forEach(p -> System.out.println("  file problem: " + p.location()));
        }
        assertThat(result.isValid()).as("the migration file has problems").isTrue();
        return result.file();
    }

    /** Rows per account name, counting both sides of a transfer. */
    private static Map<String, String> accountNotes(List<SourceRow> rows) {
        Map<String, List<SourceRecord>> byName = new TreeMap<>();
        for (SourceRow row : rows) {
            SourceRecord r = row.record();
            byName.computeIfAbsent(r.account(), k -> new ArrayList<>()).add(r);
            if (r.isTransfer()) {
                byName.computeIfAbsent(r.category(), k -> new ArrayList<>()).add(r);
            }
        }
        return byName.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> note(e.getValue())));
    }

    private static Map<SourceKey, String> categoryNotes(List<SourceRow> rows) {
        return rows.stream()
                .map(SourceRow::record)
                .filter(SourceRecord::needsCategoryMapping)
                .collect(Collectors.groupingBy(SourceKey::of))
                .entrySet()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> note(e.getValue())));
    }

    /** e.g. "312 rows, 2019-08-03 – 2026-11-01" */
    private static String note(List<SourceRecord> records) {
        Function<SourceRecord, LocalDate> date = r -> r.period().toLocalDate();
        LocalDate first = records.stream().map(date).min(LocalDate::compareTo).orElseThrow();
        LocalDate last = records.stream().map(date).max(LocalDate::compareTo).orElseThrow();
        return records.size() + (records.size() == 1 ? " row, " : " rows, ") + first + " – " + last;
    }

    private static String categoryTreePlaceholder() {
        return """

                categories:
                  # Build the target tree here (ADR-0004), then point the mappings below at it.
                  expense: []
                  income: []

                """;
    }
}
