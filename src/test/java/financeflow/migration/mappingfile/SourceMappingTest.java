package financeflow.migration.mappingfile;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.CategoryKind;
import financeflow.migration.domain.CategoryPath;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceMapping;
import financeflow.migration.domain.SourceReadResult;
import financeflow.migration.domain.SourceRow;
import financeflow.migration.domain.SourceType;
import financeflow.migration.domain.Unmapped;
import financeflow.migration.moneymanager.MoneyManagerCsv;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * Mapping resolution (FR-IMP-2, ADR-0008 step 6) with the CSV fixture and its migration file. Lives next to the YAML
 * reader because it reads the real fixture files; the CSV is read with the real Money Manager reader too.
 */
class SourceMappingTest {

    private static final Path CSV = Path.of("docs/import/fixtures/money-manager-sample.csv");

    private final YamlMigrationFileReader fileReader = new YamlMigrationFileReader();
    private final List<SourceRow> rows = readCsv();
    private final String fixtureYaml = readYaml();

    @Test
    void everyFixtureRowIsMapped() {
        Unmapped unmapped = mapping(fixtureYaml).unmapped(rows);

        assertThat(unmapped.isEmpty()).isTrue();
        assertThat(unmapped.toYaml()).isEmpty();
    }

    @Test
    void resolvesAccountsAndCategories() {
        SourceMapping mapping = mapping(fixtureYaml);

        assertThat(mapping.account("Altes Girokonto"))
                .hasValueSatisfying(a -> assertThat(a.closedOn()).isNotNull());
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Freizeit (alt)", "Friseur")))
                .contains(new CategoryPath(CategoryKind.EXPENSE, "Gesundheit", "Friseur"));
        // a row without subcategory maps to the main category only (ADR-0004 rule 13)
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Gesundheit", null)))
                .contains(new CategoryPath(CategoryKind.EXPENSE, "Gesundheit", null));
        // a source name containing the path separator is fine: the key has separate fields
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Verträge/Abos", "Handy Vertrag")))
                .isPresent();
    }

    @Test
    void keyIsTypeCategoryAndSubcategoryNeverANameAlone() {
        SourceMapping mapping = mapping(fixtureYaml);

        // "Sonstige" is mapped as income; the same name as an expense is a different key
        assertThat(mapping.category(new SourceKey(SourceType.INCOME, "Sonstige", null)))
                .isPresent();
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Sonstige", null)))
                .isEmpty();
        // "Kino" exists under two source categories, each mapped on its own
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Freizeit", "Kino")))
                .isPresent();
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Freizeit", null)))
                .isEmpty();
    }

    @Test
    void unmappedAccountsAndCombinationsAreReported() {
        String yaml = fixtureYaml
                .replace("    source_names: [Bargeld]\n", "    source_names: [Kasse]\n")
                .replace(
                        "  - source: { type: \"Exp.\", category: Restaurant, subcategory: Café }\n"
                                + "    target: Ausgabe/Essen & Trinken/Café\n",
                        "");

        Unmapped unmapped = mapping(yaml).unmapped(rows);

        // Bargeld appears as an account and as the counter-account of a transfer; reported once
        assertThat(unmapped.accounts()).containsExactly("Bargeld");
        // two "Café" rows (the two coffees), one combination
        assertThat(unmapped.categories()).containsExactly(new SourceKey(SourceType.EXPENSE, "Restaurant", "Café"));
    }

    @Test
    void balanceCorrectionsNeedNoCategoryMapping() {
        // the fixture has "Modified Bal." rows as Exp., Income Balance and Expense Balance, and no mapping for them
        assertThat(rows).anySatisfy(row -> assertThat(row.record().category()).isEqualTo("Modified Bal."));
        assertThat(mapping(fixtureYaml).unmapped(rows).categories()).isEmpty();
    }

    @Test
    void unmappedYamlIsPasteReady() {
        String yaml = fixtureYaml.replace(
                "  - source: { type: Income, category: Zinsen & Dividenden, subcategory: \"\" }\n"
                        + "    target: Einnahme/Kapitalerträge\n",
                "");

        String snippet = mapping(yaml).unmapped(rows).toYaml();

        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, Object>>> parsed = new Yaml().load(snippet);
        Map<String, Object> entry = parsed.get("mappings").getFirst();
        assertThat(entry.get("source"))
                .isEqualTo(Map.of("type", "Income", "category", "Zinsen & Dividenden", "subcategory", ""));
        assertThat(entry.get("target")).isEqualTo("Einnahme/TODO");
    }

    @Test
    void notesBecomeCommentsAboveTheirEntries() {
        String yaml = fixtureYaml.replace(
                "  - source: { type: Income, category: Zinsen & Dividenden, subcategory: \"\" }\n"
                        + "    target: Einnahme/Kapitalerträge\n",
                "");
        SourceKey key = new SourceKey(SourceType.INCOME, "Zinsen & Dividenden", null);

        String snippet = mapping(yaml).unmapped(rows).toYaml(Map.of(), Map.of(key, "1 row, 2025-02-17 – 2025-02-17"));

        assertThat(snippet).contains("  # 1 row, 2025-02-17 – 2025-02-17\n  - source: { type: \"Income\"");
        assertThat((Object) new Yaml().load(snippet)).isNotNull(); // comments keep it valid YAML
    }

    @Test
    void pastedSnippetFailsUntilTheTodosAreFilledIn() {
        String withoutBargeld = fixtureYaml.replace("    source_names: [Bargeld]\n", "    source_names: [Kasse]\n");
        String snippet = mapping(withoutBargeld).unmapped(rows).toYaml();

        // paste the accounts entry under "accounts:" without filling in kind and scope
        String pasted = withoutBargeld.replace("accounts:\n", snippet);

        MigrationFileResult result = fileReader.read(pasted.getBytes(StandardCharsets.UTF_8));
        assertThat(result.isValid()).isFalse();
        assertThat(result.problems()).anySatisfy(p -> assertThat(p.message()).contains("'TODO' is not one of"));
    }

    @Test
    void savingAMappingAppliesToEveryLaterRun() {
        String withoutCafe = fixtureYaml.replace(
                "  - source: { type: \"Exp.\", category: Restaurant, subcategory: Café }\n"
                        + "    target: Ausgabe/Essen & Trinken/Café\n",
                "");
        assertThat(mapping(withoutCafe).unmapped(rows).isEmpty()).isFalse();

        // the mapping is "saved" by adding it to the file; every later run reads the file again
        String saved = withoutCafe.replace(
                "mappings:\n",
                "mappings:\n  - source: { type: \"Exp.\", category: Restaurant, subcategory: Café }\n"
                        + "    target: Ausgabe/Essen & Trinken/Café\n");

        assertThat(mapping(saved).unmapped(rows).isEmpty()).isTrue();
        assertThat(mapping(saved).unmapped(rows).isEmpty()).isTrue(); // and again, nothing is consumed
    }

    @Test
    void renamingACategoryOnlyInTheTreeIsCaughtBeforeTheImport() {
        // renamed in the tree, but the mappings still point to the old name path
        String renamed = fixtureYaml.replace("    - name: Gesundheit\n", "    - name: Gesundheit & Pflege\n");

        MigrationFileResult result = fileReader.read(renamed.getBytes(StandardCharsets.UTF_8));

        assertThat(result.isValid()).isFalse();
        assertThat(result.problems())
                .extracting(p -> p.message())
                .contains(
                        "category 'Ausgabe/Gesundheit/Friseur' doesn't exist in the category tree",
                        "category 'Ausgabe/Gesundheit' doesn't exist in the category tree");
    }

    @Test
    void renamingACategoryInTreeAndMappingsMovesAllItsHistory() {
        String renamed = fixtureYaml
                .replace("    - name: Gesundheit\n", "    - name: Gesundheit & Pflege\n")
                .replace("target: Ausgabe/Gesundheit", "target: Ausgabe/Gesundheit & Pflege");

        SourceMapping mapping = mapping(renamed);

        // the source rows (history) are untouched and resolve to the new name; nothing is left unmapped
        assertThat(mapping.unmapped(rows).isEmpty()).isTrue();
        assertThat(mapping.category(new SourceKey(SourceType.EXPENSE, "Freizeit (alt)", "Friseur")))
                .contains(new CategoryPath(CategoryKind.EXPENSE, "Gesundheit & Pflege", "Friseur"));
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private SourceMapping mapping(String yaml) {
        MigrationFileResult result = fileReader.read(yaml.getBytes(StandardCharsets.UTF_8));
        assertThat(result.problems()).isEmpty();
        return new SourceMapping(result.file());
    }

    private static List<SourceRow> readCsv() {
        try {
            SourceReadResult result = MoneyManagerCsv.read(Files.readAllBytes(CSV));
            assertThat(result.problems()).isEmpty();
            return result.rows();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readYaml() {
        try {
            return Files.readString(YamlMigrationFileReaderTest.FIXTURE, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
