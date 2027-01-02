package financeflow.migration;

import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.IMPORT_ACCOUNT_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_CATEGORY_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_RUN;
import static financeflow.ledger.schema.Tables.IMPORT_SOURCE_ROW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.PostgresTestConfiguration;
import financeflow.ledger.AccountService;
import financeflow.ledger.BookingService;
import financeflow.ledger.CategoryService;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.migration.ImportBatch.State;
import financeflow.migration.MigrationServiceIT.MutableClock;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceType;
import financeflow.shared.Money;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Month-by-month imports after the first one (WP-52, ADR-0013) against a real PostgreSQL. Every test starts with the
 * first import of the February 2025 fixture; the clock stands in November 2026 unless a test moves it.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import({PostgresTestConfiguration.class, MigrationServiceIT.Clocks.class})
class RecurringImportIT {

    private static final String HEADER =
            "Period;Accounts;Category;Subcategory;Note;EUR;Income/Expense;Tag;Description;Amount;Currency;Accounts";
    private static final String MARCH = "CASHBOOK_2025-03-01~2025-03-31.csv";
    private static final String APRIL = "CASHBOOK_2025-04-01~2025-04-30.csv";

    /** March: salary, groceries, a transfer pair, a balance correction. */
    private static final byte[] MARCH_ROWS = csv(
            "28.03.2025, 09:00:00;Girokonto;Gehalt;Arbeitgeber A;;2850,40;Income;;;2850,40;EUR;2850,40",
            "15.03.2025, 18:00:00;Girokonto;Lebensmittel;Supermarkt;Supermarkt;40,10;Exp.;;;40,10;EUR;40,10",
            "10.03.2025, 10:00:00;Tagesgeld;Girokonto;;;100;Transfer-In;;;100;EUR;100",
            "10.03.2025, 10:00:00;Girokonto;Tagesgeld;;;100;Transfer-Out;;;100;EUR;100",
            "05.03.2025, 12:00:00;Bargeld;Modified Bal.;;;1,50;Expense Balance;;;1,50;EUR;1,50");

    private static final byte[] APRIL_ROWS = csv(
            "20.04.2025, 18:00:00;Girokonto;Lebensmittel;Drogerie;Drogerie;12;Exp.;;;12;EUR;12",
            "02.04.2025, 08:00:00;Bargeld;Restaurant;Café;Café;3,8;Exp.;;;3,8;EUR;3,8");

    @Autowired
    private MigrationService service;

    @Autowired
    private DSLContext dsl;

    @Autowired
    private MutableClock clock;

    @Autowired
    private AccountService accounts;

    @Autowired
    private CategoryService categories;

    @Autowired
    private BookingService bookings;

    @BeforeEach
    void firstImport() throws IOException {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        clock.set(java.time.Instant.parse("2026-11-15T10:00:00Z"));
        // The import runs while capture is off, as on the Mac mini (WP-53)
        dsl.execute("UPDATE capture_setting SET enabled = false, enabled_since = NULL");
        service.current().ifPresent(b -> {
            if (b.state() == State.READY || b.state() == State.BLOCKED) {
                service.discard(b.id());
            }
        });
        String fixture = Files.readString(Path.of("docs/import/fixtures/money-manager-sample.csv"))
                + "\r\n01.02.2025, 08:00:00;Altes Girokonto;Sonstige;;;80,98;Income;;;80,98;EUR;80,98";
        byte[] yaml = Files.readAllBytes(Path.of("docs/import/fixtures/migration-sample.yaml"));
        ImportBatch first = service.commit(
                service.analyze(fixture.getBytes(StandardCharsets.UTF_8), MigrationServiceIT.FEBRUARY, yaml)
                        .id());
        assertThat(first.state()).isEqualTo(State.COMMITTED);
    }

    // --- consecutive months ------------------------------------------------------------------------------------------

    @Test
    void twoConsecutiveMonthsUseTheStoredMappings() {
        Money giroBefore = balance("Girokonto");

        ImportBatch march = service.analyze(MARCH_ROWS, MARCH, null);

        assertThat(march.state()).isEqualTo(State.READY);
        Preview p = march.preview();
        assertThat(p.firstImport()).isFalse();
        assertThat(p.period()).isEqualTo(new Preview.Period(MARCH, date(3, 1), date(3, 31), false));
        assertThat(p.income()).isEqualTo(1);
        assertThat(p.expenses()).isEqualTo(1);
        assertThat(p.transfers()).isEqualTo(1);
        assertThat(p.corrections()).isEqualTo(1);
        assertThat(p.replaced().total()).isZero();
        // S-2.2: the balance after the import, to compare with Money Manager
        Money expected = giroBefore.plus(Money.ofCents(285_040 - 4_010 - 10_000));
        assertThat(previewBalance(p, "Girokonto")).isEqualTo(expected);
        assertThat(dsl.fetchCount(IMPORT_RUN)).isEqualTo(1); // dry run only

        assertThat(service.commit(march.id()).state()).isEqualTo(State.COMMITTED);
        assertThat(balance("Girokonto")).isEqualTo(expected);
        assertThat(commitOk(APRIL_ROWS, APRIL).preview().expenses()).isEqualTo(2);

        assertThat(service.runs())
                .extracting(r -> r.fileName())
                .containsExactly(APRIL, MARCH, MigrationServiceIT.FEBRUARY);
        // S-2.1 per import: every line of every import exactly once
        assertThat(lineage(MARCH)).isEqualTo(5);
        assertThat(lineage(APRIL)).isEqualTo(2);
    }

    @Test
    void sameMonthTwiceReplacesIt() {
        commitOk(MARCH_ROWS, MARCH);
        int bookingsBefore = dsl.fetchCount(BOOKING);
        Money giro = balance("Girokonto");

        ImportBatch again = service.analyze(MARCH_ROWS, MARCH, null);

        assertThat(again.state()).isEqualTo(State.READY);
        assertThat(again.preview().replaced().imported()).isEqualTo(4); // 5 lines, the transfer is one booking
        assertThat(again.preview().replaced().others()).isEmpty();
        service.commit(again.id());
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(bookingsBefore);
        assertThat(balance("Girokonto")).isEqualTo(giro);
        assertThat(service.runs().getFirst().replaced()).isEqualTo(4);
        assertThat(service.runs().get(1).remainingLines()).isZero(); // the first March import is fully replaced
    }

    @Test
    void overlappingRangeReplacesEveryMonthInIt() {
        commitOk(MARCH_ROWS, MARCH);
        commitOk(APRIL_ROWS, APRIL);
        byte[] both = csv(Stream.concat(lines(APRIL_ROWS), lines(MARCH_ROWS)).toArray(String[]::new));

        ImportBatch range = commitOk(both, "CASHBOOK_2025-03-01~2025-04-30.csv");

        assertThat(range.preview().replaced().imported()).isEqualTo(6);
        assertThat(dsl.fetchCount(BOOKING, BOOKING.BOOKING_DATE.between(date(3, 1), date(4, 30))))
                .isEqualTo(6);
    }

    // --- period and gap ----------------------------------------------------------------------------------------------

    @Test
    void gapBlocksAndNamesTheMissingMonth() {
        ImportBatch april = service.analyze(APRIL_ROWS, APRIL, null);

        assertThat(april.state()).isEqualTo(State.BLOCKED);
        assertThat(april.preview().problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.GAP);
            assertThat(p.message()).contains("März 2025");
        });
    }

    @Test
    void fileNameWithoutPeriodAndRowsOutsideItBlock() {
        assertThat(types(service.analyze(MARCH_ROWS, "export.csv", null))).contains(Type.PERIOD);
        assertThat(service.analyze(MARCH_ROWS, "CASHBOOK_2025-03-01~2025-03-20.csv", null)
                        .preview()
                        .problems())
                .extracting(ImportProblem::type)
                .contains(Type.PERIOD, Type.OUT_OF_PERIOD);
    }

    @Test
    void fullExportMayStartOnAnyDayButALaterMonthMayNot() {
        assertThat(types(service.analyze(MARCH_ROWS, "CASHBOOK_2025-03-02~2025-03-31.csv", null)))
                .containsExactly(Type.PERIOD); // February was imported, 1 March would be missing

        dsl.deleteFrom(IMPORT_SOURCE_ROW).execute();
        dsl.deleteFrom(IMPORT_RUN).execute();
        dsl.deleteFrom(BOOKING).execute();
        String full = "CASHBOOK_2016-12-02~2025-03-31.csv";
        commitOk(MARCH_ROWS, full);
        commitOk(MARCH_ROWS, full); // the same full export again
        commitOk(APRIL_ROWS, APRIL);
    }

    @Test
    void runningMonthIsIncompleteAndMustBeImportedAgain() {
        clock.set(java.time.Instant.parse("2025-04-15T10:00:00Z"));
        commitOk(MARCH_ROWS, MARCH);

        ImportBatch april = commitOk(APRIL_ROWS, APRIL);
        assertThat(april.preview().period().incomplete()).isTrue();

        clock.advance(Duration.ofDays(30)); // mid-May
        byte[] may = csv("02.05.2025, 08:00:00;Bargeld;Restaurant;Café;Café;3,8;Exp.;;;3,8;EUR;3,8");
        ImportBatch mayOnly = service.analyze(may, "CASHBOOK_2025-05-01~2025-05-31.csv", null);
        assertThat(mayOnly.preview().problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.GAP);
            assertThat(p.message()).contains("April 2025", "unvollständig");
        });

        byte[] aprilAndMay = csv(Stream.concat(lines(may), lines(APRIL_ROWS)).toArray(String[]::new));
        ImportBatch both = commitOk(aprilAndMay, "CASHBOOK_2025-04-01~2025-05-31.csv");
        assertThat(both.preview().period().incomplete()).isTrue();
        assertThat(both.preview().replaced().imported()).isEqualTo(2);
    }

    @Test
    void migrationFileOnALaterImportIsAProblem() throws IOException {
        byte[] yaml = Files.readAllBytes(Path.of("docs/import/fixtures/migration-sample.yaml"));

        assertThat(types(service.analyze(MARCH_ROWS, MARCH, yaml))).contains(Type.LEDGER_NOT_EMPTY);
    }

    // --- mappings in the wizard --------------------------------------------------------------------------------------

    @Test
    void newCombinationIsMappedInTheWizardAndStored() {
        byte[] march = csv("12.03.2025, 12:00:00;Girokonto;Lebensmittel;Bio-Laden;;9,99;Exp.;;;9,99;EUR;9,99");
        ImportBatch blocked = service.analyze(march, MARCH, null);
        assertThat(blocked.state()).isEqualTo(State.BLOCKED);
        SourceKey bio = new SourceKey(SourceType.EXPENSE, "Lebensmittel", "Bio-Laden");
        assertThat(blocked.preview().unmappedCategories()).containsExactly(new Preview.UnmappedCategory(bio, 1));
        long supermarkt = category("Supermarkt");

        ImportBatch ready = service.choose(blocked.id(), List.of(new MappingChoice.ToCategory(bio, supermarkt)));

        assertThat(ready.id()).isEqualTo(blocked.id());
        assertThat(ready.state()).isEqualTo(State.READY);
        assertThat(ready.preview().chosen())
                .containsExactly(new Preview.ChosenMapping(
                        "Exp. · Lebensmittel · Bio-Laden", "Ausgabe/Essen & Trinken/Supermarkt", false));
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isEqualTo(19); // not before the commit
        service.commit(ready.id());
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isEqualTo(20);

        // the next month knows it
        byte[] april = csv("12.04.2025, 12:00:00;Girokonto;Lebensmittel;Bio-Laden;;5;Exp.;;;5;EUR;5");
        assertThat(service.analyze(april, APRIL, null).state()).isEqualTo(State.READY);
    }

    @Test
    void namesThatExistInFinanceFlowAreMappedWithoutAsking() {
        dsl.deleteFrom(IMPORT_ACCOUNT_MAPPING).execute();
        dsl.deleteFrom(IMPORT_CATEGORY_MAPPING).execute();
        byte[] march = csv(
                "13.03.2025, 12:00:00;girokonto;Freizeit;Kino;;9;Exp.;;;9;EUR;9",
                "12.03.2025, 12:00:00;Bargeld;Sonstige;;;5;Income;;;5;EUR;5");

        ImportBatch batch = service.analyze(march, MARCH, null);

        assertThat(batch.preview().problems()).isEmpty();
        assertThat(batch.preview().chosen())
                .extracting(Preview.ChosenMapping::target)
                .containsExactlyInAnyOrder("Girokonto", "Bargeld", "Ausgabe/Freizeit/Kino", "Einnahme/Sonstige");
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isZero(); // not before the commit
        service.commit(batch.id());
        assertThat(dsl.fetchCount(IMPORT_ACCOUNT_MAPPING)).isEqualTo(2);
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isEqualTo(2);
    }

    @Test
    void sameNameOfTheOtherKindOrArchivedIsStillAsked() {
        byte[] march = csv(
                "13.03.2025, 12:00:00;Girokonto;Freizeit;Kino;;9;Income;;;9;EUR;9",
                "12.03.2025, 12:00:00;Girokonto;Abos & Verträge;Zeitschrift;;5;Exp.;;;5;EUR;5");
        dsl.deleteFrom(IMPORT_CATEGORY_MAPPING).execute();

        ImportBatch batch = service.analyze(march, MARCH, null);

        assertThat(batch.preview().unmappedCategories()).hasSize(2);
    }

    @Test
    void backfillRestoresTheMappingsFromTheImportedLines() throws IOException {
        var accountsBefore = dsl.select(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME, IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID)
                .from(IMPORT_ACCOUNT_MAPPING)
                .fetchMap(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME, IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID);
        int categoriesBefore = dsl.fetchCount(IMPORT_CATEGORY_MAPPING);
        dsl.deleteFrom(IMPORT_ACCOUNT_MAPPING).execute();
        dsl.deleteFrom(IMPORT_CATEGORY_MAPPING).execute();
        String backfill = Files.readString(Path.of("src/main/resources/db/migration/V21__import_mapping_backfill.sql"));

        dsl.transaction(tx -> tx.dsl().connection(c -> {
            try (var statement = c.createStatement()) {
                statement.execute(backfill);
            }
        }));

        assertThat(dsl.select(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME, IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID)
                        .from(IMPORT_ACCOUNT_MAPPING)
                        .fetchMap(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME, IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID))
                .isEqualTo(accountsBefore);
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isEqualTo(categoriesBefore);
        assertThat(service.analyze(MARCH_ROWS, MARCH, null).state()).isEqualTo(State.READY);
    }

    @Test
    void wrongKindOrArchivedCategoryIsRejected() {
        SourceKey bio = new SourceKey(SourceType.EXPENSE, "Lebensmittel", "Bio-Laden");
        ImportBatch blocked = service.analyze(
                csv("12.03.2025, 12:00:00;Girokonto;Lebensmittel;Bio-Laden;;9,99;Exp.;;;9,99;EUR;9,99"), MARCH, null);

        assertThatThrownBy(() ->
                        service.choose(blocked.id(), List.of(new MappingChoice.ToCategory(bio, category("Gehalt")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.choose(
                        blocked.id(), List.of(new MappingChoice.ToCategory(bio, category("Zeitschrift")))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void newAccountIsCreatedWithTheCommitOnly() {
        byte[] march = csv(
                "03.03.2025, 10:00:00;Kreditkarte;Lebensmittel;Supermarkt;;20;Exp.;;;20;EUR;20",
                "01.03.2025, 10:00:00;Kreditkarte;Girokonto;;;50;Transfer-In;;;50;EUR;50",
                "01.03.2025, 10:00:00;Girokonto;Kreditkarte;;;50;Transfer-Out;;;50;EUR;50");
        ImportBatch blocked = service.analyze(march, MARCH, null);
        assertThat(blocked.preview().unmappedAccounts()).containsExactly(new Preview.UnmappedAccount("Kreditkarte", 3));

        ImportBatch ready = service.choose(
                blocked.id(),
                List.of(new MappingChoice.NewAccount(
                        "Kreditkarte", "Visa", AccountKind.CHECKING, AccountScope.PRIVATE, null)));

        assertThat(ready.state()).isEqualTo(State.READY);
        assertThat(ready.preview().accounts())
                .filteredOn(a -> a.name().equals("Visa"))
                .singleElement()
                .satisfies(a -> {
                    assertThat(a.created()).isTrue();
                    assertThat(a.balance()).isEqualTo(Money.ofCents(3_000));
                });
        assertThat(accounts.list()).noneMatch(a -> a.name().equals("Visa"));

        service.commit(ready.id());
        assertThat(balance("Visa")).isEqualTo(Money.ofCents(3_000));
        assertThat(dsl.fetchValue(
                        IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID, IMPORT_ACCOUNT_MAPPING.SOURCE_NAME.eq("Kreditkarte")))
                .isEqualTo(accountId("Visa"));
    }

    // --- replace and closed accounts ---------------------------------------------------------------------------------

    @Test
    void replaceDeletesCapturedBookingsAndListsThem() {
        commitOk(MARCH_ROWS, MARCH);
        bookings.create(
                Booking.expense(
                        date(3, 20), Money.ofCents(999), accountId("Girokonto"), category("Kino"), "Kino", null),
                null);

        ImportBatch again = service.analyze(MARCH_ROWS, MARCH, null);

        assertThat(again.preview().replaced().imported()).isEqualTo(4);
        assertThat(again.preview().replaced().others()).singleElement().satisfies(b -> {
            assertThat(b.kind()).isEqualTo(BookingKind.EXPENSE);
            assertThat(b.amount()).isEqualTo(Money.ofCents(999));
            assertThat(b.account()).isEqualTo("Girokonto");
            assertThat(b.counterpart()).isEqualTo("Ausgabe/Freizeit/Kino");
        });
        service.commit(again.id());
        assertThat(dsl.fetchCount(BOOKING, BOOKING.AMOUNT.eq(Money.ofCents(999))))
                .isZero();
    }

    @Test
    void rowOnAClosedAccountBlocks() {
        byte[] march = csv("03.03.2025, 10:00:00;Altes Girokonto;Gesundheit;;;10;Exp.;;;10;EUR;10");

        ImportBatch batch = service.analyze(march, MARCH, null);

        assertThat(batch.preview().problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.CLOSED_ACCOUNT);
            assertThat(p.message()).contains("Altes Girokonto", "geschlossen");
        });
    }

    @Test
    void replaceThatLeavesAClosedAccountUnbalancedBlocks() throws IOException {
        byte[] february = Files.readAllBytes(Path.of("docs/import/fixtures/money-manager-sample.csv"));

        ImportBatch batch = service.analyze(february, MigrationServiceIT.FEBRUARY, null);

        assertThat(types(batch)).containsOnly(Type.CLOSED_ACCOUNT);
        assertThat(batch.preview().problems().getFirst().message()).contains("Altes Girokonto", "0,00");
    }

    @Test
    void historyWithClosedAccountsAndArchivedCategoriesCanBeImportedAgain() throws IOException {
        List<Money> before =
                accounts.list().stream().map(a -> balance(a.name())).toList();
        int bookingsBefore = dsl.fetchCount(BOOKING);
        // everything but accounts, categories and mappings is gone
        dsl.deleteFrom(IMPORT_SOURCE_ROW).execute();
        dsl.deleteFrom(IMPORT_RUN).execute();
        dsl.deleteFrom(BOOKING).execute();
        String february = Files.readString(Path.of("docs/import/fixtures/money-manager-sample.csv"))
                + "\r\n01.02.2025, 08:00:00;Altes Girokonto;Sonstige;;;80,98;Income;;;80,98;EUR;80,98";

        commitOk(february.getBytes(StandardCharsets.UTF_8), MigrationServiceIT.FEBRUARY);
        commitOk(february.getBytes(StandardCharsets.UTF_8), MigrationServiceIT.FEBRUARY); // and replaced

        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(bookingsBefore);
        assertThat(accounts.list()).extracting(a -> balance(a.name())).containsExactlyElementsOf(before);
    }

    @Test
    void failedCommitWritesNothing() {
        commitOk(MARCH_ROWS, MARCH);
        int bookingsBefore = dsl.fetchCount(BOOKING);
        int linesBefore = dsl.fetchCount(IMPORT_SOURCE_ROW);
        ImportBatch april = service.analyze(APRIL_ROWS, APRIL, null);
        assertThat(april.state()).isEqualTo(State.READY);
        // the ledger changes between preview and confirm: Bargeld is closed behind the import's back
        dsl.execute("UPDATE account SET closed_on = DATE '2025-04-01' WHERE name = 'Bargeld'");

        ImportBatch failed = service.commit(april.id());

        assertThat(failed.state()).isEqualTo(State.FAILED);
        assertThat(failed.failure()).contains("nothing was written", "Bargeld");
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(bookingsBefore);
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isEqualTo(linesBefore);
        assertThat(dsl.fetchCount(IMPORT_RUN)).isEqualTo(2);
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private ImportBatch commitOk(byte[] rows, String fileName) {
        ImportBatch batch = service.analyze(rows, fileName, null);
        assertThat(batch.preview().problems()).isEmpty();
        ImportBatch committed = service.commit(batch.id());
        assertThat(committed.state()).isEqualTo(State.COMMITTED);
        return committed;
    }

    private static byte[] csv(String... rows) {
        return Stream.concat(Stream.of(HEADER), Stream.of(rows))
                .collect(Collectors.joining("\r\n"))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static Stream<String> lines(byte[] csv) {
        return new String(csv, StandardCharsets.UTF_8).lines().skip(1);
    }

    private static LocalDate date(int month, int day) {
        return LocalDate.of(2025, month, day);
    }

    private static List<Type> types(ImportBatch batch) {
        return batch.preview().problems().stream().map(ImportProblem::type).toList();
    }

    private int lineage(String fileName) {
        return dsl.fetchCount(
                IMPORT_SOURCE_ROW,
                IMPORT_SOURCE_ROW.IMPORT_RUN_ID.in(
                        dsl.select(IMPORT_RUN.ID).from(IMPORT_RUN).where(IMPORT_RUN.FILE_NAME.eq(fileName))));
    }

    private long accountId(String name) {
        return accounts.list().stream()
                .filter(a -> a.name().equals(name))
                .findFirst()
                .orElseThrow()
                .id();
    }

    private long category(String name) {
        return categories.list().stream()
                .filter(c -> c.name().equals(name))
                .map(CategoryDetails::id)
                .findFirst()
                .orElseThrow();
    }

    private Money balance(String account) {
        return bookings.balance(accountId(account), LocalDate.of(9999, 12, 31));
    }

    private static Money previewBalance(Preview preview, String account) {
        return preview.accounts().stream()
                .filter(a -> a.name().equals(account))
                .findFirst()
                .orElseThrow()
                .balance();
    }
}
