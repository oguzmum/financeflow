package financeflow.migration.domain;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.mappingfile.MigrationFiles;
import financeflow.migration.moneymanager.MoneyManagerCsv;
import financeflow.shared.Money;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Steps 4-8 of ADR-0008 §2 with the fixtures: ignore, classify, pair, map; coverage of every line (S-2.1). */
class MigrationPlannerTest {

    static final Path CSV = Path.of("docs/import/fixtures/money-manager-sample.csv");
    static final Path YAML = Path.of("docs/import/fixtures/migration-sample.yaml");

    private static final String HEADER =
            "Period;Accounts;Category;Subcategory;Note;EUR;Income/Expense;Tag;Description;Amount;Currency;Accounts";
    private static final String TRANSFER_OUT_300 =
            "24.02.2025, 10:20:15;Geschäftskonto;Tagesgeld;;;300;Transfer-Out;;;300;EUR;300";
    private static final String SALARY =
            "28.02.2025, 09:12:44;Girokonto;Gehalt;Arbeitgeber A;;2850,40;Income;;;2850,40;EUR;2850,40";

    private final String csv = read(CSV);
    private final String yaml = read(YAML);

    @Test
    void everyFixtureLineEndsUpInExactlyOneBooking() {
        MigrationPlan plan = ok(csv, yaml);

        assertThat(plan.dataLines()).isEqualTo(30);
        assertThat(plan.count(BookingKind.EXPENSE)).isEqualTo(16);
        assertThat(plan.count(BookingKind.INCOME)).isEqualTo(5);
        assertThat(plan.count(BookingKind.TRANSFER)).isEqualTo(3);
        assertThat(plan.count(BookingKind.CORRECTION)).isEqualTo(3);
        assertThat(plan.ignored()).isEmpty();
        // 16 + 5 + 2 × 3 + 3 = 30
        assertThat(plan.coveredLines()).isEqualTo(30);
        assertThat(plan.bookings().stream().flatMap(b -> b.sources().stream()).map(SourceRow::lineNo))
                .doesNotHaveDuplicates()
                .hasSize(30);
    }

    @Test
    void twoIdenticalCoffeesAreTwoBookings() {
        // ADR-0008 §3: no deduplication, both are real purchases
        List<PlannedBooking> coffees = ok(csv, yaml).bookings().stream()
                .filter(b -> b.date().equals(LocalDate.of(2025, 2, 22)))
                .toList();

        assertThat(coffees).hasSize(2).allSatisfy(b -> {
            assertThat(b.kind()).isEqualTo(BookingKind.EXPENSE);
            assertThat(b.amount()).isEqualTo(Money.ofCents(380));
            assertThat(b.category())
                    .isEqualTo(
                            CategoryPath.parse("Ausgabe/Essen & Trinken/Café").orElseThrow());
        });
    }

    @Test
    void bothHalvesOfATransferBecomeOneTransfer() {
        PlannedBooking transfer = bookingFrom(ok(csv, yaml), 8);

        assertThat(transfer.kind()).isEqualTo(BookingKind.TRANSFER);
        assertThat(transfer.account()).isEqualTo("Geschäftskonto");
        assertThat(transfer.toAccount()).isEqualTo("Tagesgeld");
        assertThat(transfer.amount()).isEqualTo(Money.ofCents(30_000));
        assertThat(transfer.sources()).extracting(SourceRow::lineNo).containsExactly(7, 8);
    }

    @Test
    void everyFormOfBalanceCorrectionStaysACorrection() {
        MigrationPlan plan = ok(csv, yaml);

        // "Modified Bal." as Exp., as Income Balance and as Expense Balance (ADR-0002 rule 7)
        assertCorrection(bookingFrom(plan, 9), CorrectionDirection.DECREASE, 430);
        assertCorrection(bookingFrom(plan, 12), CorrectionDirection.INCREASE, 15_237);
        assertCorrection(bookingFrom(plan, 18), CorrectionDirection.DECREASE, 250);
    }

    @Test
    void unpairedTransferHalfIsAProblemAndNeverInvented() {
        PlanResult result = plan(csv.replace(TRANSFER_OUT_300 + "\r\n", ""), yaml);

        assertThat(result.isOk()).isFalse();
        assertThat(result.problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.UNPAIRED_TRANSFER);
            assertThat(p.lineNo()).isEqualTo(7);
        });
    }

    @Test
    void transferBetweenTwoNamesOfTheSameAccountIsAProblem() {
        String merged = yaml.replace(
                        "    source_names: [Tagesgeld]\n", "    source_names: [Tagesgeld, Geschäftskonto]\n")
                .replace(
                        "  - name: Geschäftskonto\n    kind: checking\n    scope: business\n"
                                + "    source_names: [Geschäftskonto]\n",
                        "");

        PlanResult result = plan(csv, merged);

        assertThat(result.problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.TRANSFER_TO_SELF);
            assertThat(p.lineNo()).isEqualTo(8);
        });
    }

    @Test
    void ignoredLineIsCoveredWithItsReason() {
        MigrationPlan plan = ok(csv, withIgnore(yaml, SALARY, "Testeintrag"));

        assertThat(plan.ignored())
                .containsExactly(new IgnoredLine(3, SALARY, "Testeintrag", LocalDate.of(2025, 2, 28)));
        assertThat(plan.count(BookingKind.INCOME)).isEqualTo(4);
        assertThat(plan.coveredLines()).isEqualTo(30);
    }

    @Test
    void invalidLineBlocksUnlessItIsIgnored() {
        String broken = "01.01.2025, 10:00:00;Girokonto;Gehalt;;;abc;Income;;;abc;EUR;abc";
        String csvWithBrokenLine = csv + "\r\n" + broken; // the export has no line ending after the last line

        PlanResult blocked = plan(csvWithBrokenLine, yaml);
        assertThat(blocked.problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.INVALID_LINE);
            assertThat(p.lineNo()).isEqualTo(32);
        });

        MigrationPlan plan = ok(csvWithBrokenLine, withIgnore(yaml, broken, "kaputter Export"));
        assertThat(plan.dataLines()).isEqualTo(31);
        assertThat(plan.coveredLines()).isEqualTo(31);
    }

    @Test
    void ignoreEntryMatchingNoLineIsAProblem() {
        PlanResult result = plan(csv, withIgnore(yaml, "gibt es nicht", "veraltet"));

        assertThat(result.problems())
                .singleElement()
                .satisfies(p -> assertThat(p.type()).isEqualTo(Type.STALE_IGNORE));
    }

    @Test
    void unmappedNamesAreReportedOnceWithPasteReadyYaml() {
        String withoutCafe = yaml.replace(
                "  - source: { type: \"Exp.\", category: Restaurant, subcategory: Café }\n"
                        + "    target: Ausgabe/Essen & Trinken/Café\n",
                "");

        PlanResult result = plan(csv, withoutCafe);

        assertThat(result.problems())
                .singleElement()
                .satisfies(p -> assertThat(p.type()).isEqualTo(Type.UNMAPPED_CATEGORY));
        assertThat(result.unmappedYaml()).contains("category: \"Restaurant\"", "Café");
    }

    @Test
    void allProblemsAreCollectedAtOnce() {
        String csvWithProblems = csv.replace(TRANSFER_OUT_300 + "\r\n", "") + "\r\nkaputt";
        String yamlWithProblems = withIgnore(yaml, "gibt es nicht", "veraltet");

        PlanResult result = plan(csvWithProblems, yamlWithProblems);

        assertThat(result.problems())
                .extracting(ImportProblem::type)
                .containsExactlyInAnyOrder(Type.INVALID_LINE, Type.UNPAIRED_TRANSFER, Type.STALE_IGNORE);
    }

    @Test
    void headerOnlyExportPlansNothing() {
        MigrationPlan plan = ok(HEADER, yaml);

        assertThat(plan.dataLines()).isZero();
        assertThat(plan.bookings()).isEmpty();
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private static void assertCorrection(PlannedBooking b, CorrectionDirection direction, long cents) {
        assertThat(b.kind()).isEqualTo(BookingKind.CORRECTION);
        assertThat(b.direction()).isEqualTo(direction);
        assertThat(b.amount()).isEqualTo(Money.ofCents(cents));
        assertThat(b.category()).isNull();
    }

    private static PlannedBooking bookingFrom(MigrationPlan plan, int lineNo) {
        return plan.bookings().stream()
                .filter(b -> b.sources().stream().anyMatch(s -> s.lineNo() == lineNo))
                .findFirst()
                .orElseThrow();
    }

    static String withIgnore(String yaml, String raw, String reason) {
        String entry = "ignore:\n  - raw: \"" + raw.replace("\"", "\\\"") + "\"\n    reason: " + reason + "\n";
        return yaml.replace("ignore: []\n", entry);
    }

    private static MigrationPlan ok(String csv, String yaml) {
        PlanResult result = plan(csv, yaml);
        assertThat(result.problems()).isEmpty();
        return result.plan();
    }

    private static PlanResult plan(String csv, String yaml) {
        MigrationFileResult file = MigrationFiles.read(yaml);
        assertThat(file.problems()).isEmpty();
        return MigrationPlanner.plan(MoneyManagerCsv.read(csv.getBytes(StandardCharsets.UTF_8)), file.file());
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
