package financeflow.migration.mappingfile;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.migration.domain.AccountDef;
import financeflow.migration.domain.AccountKind;
import financeflow.migration.domain.CategoryDef;
import financeflow.migration.domain.CategoryKind;
import financeflow.migration.domain.CostType;
import financeflow.migration.domain.FileProblem;
import financeflow.migration.domain.MigrationFile;
import financeflow.migration.domain.MigrationFileResult;
import financeflow.migration.domain.Scope;
import financeflow.migration.domain.SubcategoryDef;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class YamlMigrationFileReaderTest {

    static final Path FIXTURE = Path.of("docs/import/fixtures/migration-sample.yaml");

    private final YamlMigrationFileReader reader = new YamlMigrationFileReader();

    // --- the fixture -------------------------------------------------------------------------------------------------

    @Test
    void fixtureIsValid() throws IOException {
        MigrationFileResult result = reader.read(Files.readAllBytes(FIXTURE));

        assertThat(result.problems()).isEmpty();
        MigrationFile file = result.file();
        assertThat(file.accounts()).hasSize(6);
        assertThat(file.categories()).hasSize(14);
        assertThat(file.mappings()).hasSize(19);
        assertThat(file.ignore()).isEmpty();
    }

    @Test
    void fixtureAccountsAreFullyTyped() throws IOException {
        MigrationFile file = reader.read(Files.readAllBytes(FIXTURE)).file();

        assertThat(file.accounts())
                .contains(
                        new AccountDef(
                                "Tagesgeld",
                                AccountKind.SAVINGS,
                                Scope.PRIVATE,
                                "Girokonto",
                                null,
                                List.of("Tagesgeld")),
                        new AccountDef(
                                "Altes Girokonto",
                                AccountKind.CHECKING,
                                Scope.PRIVATE,
                                null,
                                LocalDate.of(2025, 2, 28), // unquoted YAML date
                                List.of("Altes Girokonto")));
    }

    @Test
    void archivingAMainCategoryArchivesItsSubcategories() {
        MigrationFile file = valid("""
                version: 1
                categories:
                  expense:
                    - name: Alt
                      cost_type: variable
                      archived: true
                      subcategories: [A, { name: B, archived: false }]
                    - name: Neu
                      cost_type: fixed
                      subcategories: [C, { name: D, archived: true }]
                """);

        assertThat(file.categories())
                .containsExactly(
                        new CategoryDef(
                                CategoryKind.EXPENSE,
                                "Alt",
                                CostType.VARIABLE,
                                true,
                                List.of(new SubcategoryDef("A", true), new SubcategoryDef("B", true))),
                        new CategoryDef(
                                CategoryKind.EXPENSE,
                                "Neu",
                                CostType.FIXED,
                                false,
                                List.of(new SubcategoryDef("C", false), new SubcategoryDef("D", true))));
    }

    @Test
    void quotedDateAndNfdNamesAreAccepted() {
        MigrationFile file = valid("""
                version: 1
                accounts:
                  - name: " Cafékasse "
                    kind: cash
                    scope: private
                    closed_on: "2024-12-31"
                    source_names: [Cafékasse]
                """);

        assertThat(file.accounts().getFirst().name()).isEqualTo("Cafékasse");
        assertThat(file.accounts().getFirst().closedOn()).isEqualTo(LocalDate.of(2024, 12, 31));
    }

    // --- structural problems -----------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{1}")
    @CsvSource(delimiter = '|', textBlock = """
            'version: 2'                                                                 | version
            'accounts: []'                                                               | version
            'version: 1\\nfoo: bar'                                                      | unknown key 'foo'
            'version: 1\\naccounts:\\n  - name: A\\n    kind: checking\\n    scope: private\\n    source_names: [A]\\n    cost-type: x' | unknown key 'cost-type'
            'version: 1\\naccounts: {}'                                                  | accounts: must be a list
            'version: 1\\naccounts:\\n  - name: 2024\\n    kind: cash\\n    scope: private\\n    source_names: [x]' | must be text
            'version: 1\\naccounts:\\n  - name: A\\n    kind: credit\\n    scope: private\\n    source_names: [A]' | is not one of checking
            'version: 1\\naccounts:\\n  - name: A\\n    scope: private\\n    source_names: [A]' | accounts[0].kind: is required
            'version: 1\\naccounts:\\n  - name: A\\n    kind: cash\\n    scope: private\\n    closed_on: 31.12.2024\\n    source_names: [A]' | must be a date
            'version: 1\\ncategories:\\n  expense:\\n    - name: A\\n      cost_type: fixed\\n      archived: ja' | must be true or false
            'version: 1\\nmappings:\\n  - source: { type: Expense, category: A }\\n    target: Ausgabe/A' | unknown Money Manager type 'Expense'
            'version: 1\\nmappings:\\n  - source: { type: \"Exp.\", category: A }\\n    target: Wohnen/Miete' | is not Ausgabe/
            'version: 1\\nmappings:\\n  - target: Ausgabe/A'                              | mappings[0].source: is missing
            'version: 1\\nignore:\\n  - reason: Test'                                     | ignore[0].raw: required
            'version: 1\\naccounts: [ unclosed'                                          | not valid YAML
            """)
    void structuralProblem(String yaml, String expected) {
        assertProblem(yaml.replace("\\n", "\n"), expected);
    }

    @Test
    void allProblemsAreCollected() {
        MigrationFileResult result = reader.read(bytes("""
                version: 2
                accounts:
                  - name: A
                    kind: credit
                    scope: public
                    source_names: [A]
                mappings:
                  - source: { type: Expense, category: A }
                    target: nope
                """));

        assertThat(result.isValid()).isFalse();
        assertThat(result.problems()).hasSize(5); // version, kind, scope, type, target
    }

    // --- content problems (MigrationFileValidator) -------------------------------------------------------------------

    @Test
    void accountRules() {
        String yaml = """
                version: 1
                accounts:
                  - { name: Giro, kind: checking, scope: private, source_names: [Giro] }
                  - { name: GIRO, kind: checking, scope: private, source_names: [Giro 2] }
                  - { name: Sub, kind: savings, scope: private, parent: Giro, source_names: [Sub] }
                  - { name: SubSub, kind: savings, scope: private, parent: Sub, source_names: [SubSub] }
                  - { name: Firma, kind: savings, scope: business, parent: Giro, source_names: [Firma] }
                  - { name: Waise, kind: savings, scope: private, parent: Gibtsnicht, source_names: [Waise] }
                  - { name: Doppelt, kind: cash, scope: private, source_names: [Giro] }
                  - { name: Leer, kind: cash, scope: private }
                """;

        assertProblems(
                yaml,
                "accounts[1].name: account 'GIRO' is defined twice",
                "accounts[3].parent: 'Sub' is itself a sub-account",
                "accounts[4].parent: a sub-account must have its parent's scope",
                "accounts[5].parent: parent account 'Gibtsnicht' doesn't exist",
                "accounts[6].source_names: 'Giro' is already mapped to account 'Giro'",
                "accounts[7].source_names: needs at least one");
    }

    @Test
    void subAccountOfAClosedParentMustBeClosed() {
        assertProblems("""
                version: 1
                accounts:
                  - { name: Alt, kind: checking, scope: private, closed_on: 2021-03-31, source_names: [Alt] }
                  - { name: Sub, kind: savings, scope: private, parent: Alt, source_names: [Sub] }
                """, "accounts[1].parent: parent 'Alt' is closed");
    }

    @Test
    void categoryRules() {
        String yaml = """
                version: 1
                categories:
                  expense:
                    - { name: Wohnen, cost_type: fixed, subcategories: [Miete, miete] }
                    - { name: wohnen, cost_type: fixed }
                    - { name: Ohne Kostenart }
                    - { name: "Verträge/Abos", cost_type: fixed }
                  income:
                    - { name: Wohnen }
                    - { name: Gehalt, cost_type: fixed }
                """;

        assertProblems(
                yaml,
                "categories.expense[0].subcategories[1]: subcategory 'miete' is defined twice",
                "categories.expense[1].name: category 'wohnen' is defined twice",
                "categories.expense[2].cost_type: required for expense categories",
                "categories.expense[3].name: name must not contain '/'",
                "cost_type: only expense categories have a cost type");
    }

    @Test
    void mappingRules() {
        String yaml = """
                version: 1
                categories:
                  expense:
                    - { name: Wohnen, cost_type: fixed, subcategories: [Miete] }
                  income:
                    - { name: Gehalt }
                mappings:
                  - source: { type: "Exp.", category: Miete }
                    target: Ausgabe/Wohnen/Miete
                  - source: { type: "Exp.", category: Miete, subcategory: "" }
                    target: Ausgabe/Wohnen
                  - source: { type: "Exp.", category: Strom }
                    target: Ausgabe/Wohnen/Strom
                  - source: { type: Income, category: Lohn }
                    target: Ausgabe/Wohnen
                  - source: { type: Transfer-In, category: Giro }
                    target: Einnahme/Gehalt
                """;

        assertProblems(
                yaml,
                "mappings[1].source: this source combination is mapped twice",
                "mappings[2].target: category 'Ausgabe/Wohnen/Strom' doesn't exist",
                "mappings[3].target: 'Income' rows must map to Einnahme/",
                "mappings[4].source.type: only 'Exp.' and 'Income' rows have categories to map");
    }

    @Test
    void ignoreRules() {
        assertProblems(
                """
                version: 1
                ignore:
                  - { raw: "a;b", reason: Test }
                  - { raw: "a;b", reason: Nochmal }
                  - { raw: "c;d" }
                """,
                "ignore[1].raw: this line is ignored twice",
                "ignore[2].reason: every ignored line needs a reason");
    }

    @Test
    void ignoreRawLineIsKeptExactly() {
        MigrationFile file = valid("""
                version: 1
                ignore:
                  - { raw: " 01.01.2025, 10:00:00;Giro;Test;;;1;Exp.;;;1;EUR;1 ", reason: Testeintrag }
                """);

        assertThat(file.ignore().getFirst().raw()).isEqualTo(" 01.01.2025, 10:00:00;Giro;Test;;;1;Exp.;;;1;EUR;1 ");
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private MigrationFile valid(String yaml) {
        MigrationFileResult result = reader.read(bytes(yaml));
        assertThat(result.problems()).isEmpty();
        return result.file();
    }

    private void assertProblem(String yaml, String expected) {
        MigrationFileResult result = reader.read(bytes(yaml));
        assertThat(result.isValid()).isFalse();
        assertThat(result.problems())
                .map(FileProblem::toString)
                .anySatisfy(p -> assertThat(p).contains(expected));
    }

    private void assertProblems(String yaml, String... expected) {
        MigrationFileResult result = reader.read(bytes(yaml));
        List<String> problems =
                result.problems().stream().map(FileProblem::toString).toList();
        assertThat(problems).hasSize(expected.length);
        for (String e : expected) {
            assertThat(problems).anySatisfy(p -> assertThat(p).contains(e));
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
