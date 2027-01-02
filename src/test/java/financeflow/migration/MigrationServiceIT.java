package financeflow.migration;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;
import static financeflow.ledger.schema.Tables.IMPORT_ACCOUNT_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_CATEGORY_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_SOURCE_ROW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.PostgresTestConfiguration;
import financeflow.migration.ImportBatch.State;
import financeflow.migration.domain.ImportProblem;
import financeflow.migration.domain.ImportProblem.Type;
import financeflow.shared.Money;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The whole migration against a real PostgreSQL (WP-24): dry run, commit, guard and lineage. No test transaction, so
 * every rollback is real.
 *
 * <p>The fixture's closed account "Altes Girokonto" ends at −80,98 €, so the fixture as-is must be blocked. The happy
 * path adds one income line that brings it to 0 before its closing date.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import({PostgresTestConfiguration.class, MigrationServiceIT.Clocks.class})
class MigrationServiceIT {

    /** The fixture's period (the clock is in November 2026, so February 2025 is complete). */
    static final String FEBRUARY = "CASHBOOK_2025-02-01~2025-02-28.csv";

    private static final String BALANCING_LINE =
            "\r\n01.02.2025, 08:00:00;Altes Girokonto;Sonstige;;;80,98;Income;;;80,98;EUR;80,98";

    @Autowired
    private MigrationService service;

    @Autowired
    private DSLContext dsl;

    @Autowired
    private MutableClock clock;

    private byte[] csv;
    private byte[] balancedCsv;
    private byte[] yaml;

    @BeforeEach
    void setUp() throws IOException {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        clock.set(Instant.parse("2026-11-15T10:00:00Z"));
        String fixture = Files.readString(Path.of("docs/import/fixtures/money-manager-sample.csv"));
        csv = fixture.getBytes(StandardCharsets.UTF_8);
        balancedCsv = (fixture + BALANCING_LINE).getBytes(StandardCharsets.UTF_8);
        yaml = Files.readAllBytes(Path.of("docs/import/fixtures/migration-sample.yaml"));
        // a fresh batch per test; an old one from the previous test would otherwise still be current
        service.current().ifPresent(b -> {
            if (b.state() == State.READY || b.state() == State.BLOCKED) {
                service.discard(b.id());
            }
        });
    }

    // --- dry run (FR-IMP-1, ADR-0008 §4)
    // ------------------------------------------------------------------------------

    @Test
    void dryRunShowsTheResultAndWritesNothing() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);

        assertThat(batch.state()).isEqualTo(State.READY);
        Preview preview = batch.preview();
        assertThat(preview.problems()).isEmpty();
        assertThat(preview.dataLines()).isEqualTo(31);
        assertThat(preview.income()).isEqualTo(6);
        assertThat(preview.expenses()).isEqualTo(16);
        assertThat(preview.transfers()).isEqualTo(3);
        assertThat(preview.corrections()).isEqualTo(3);
        assertThat(preview.ignored()).isZero();
        assertThat(balanceOf(preview, "Girokonto")).isEqualTo(Money.ofCents(9_335));
        assertThat(balanceOf(preview, "Bargeld")).isEqualTo(Money.ofCents(4_350));
        assertThat(balanceOf(preview, "Tagesgeld")).isEqualTo(Money.ofCents(44_255));
        assertThat(balanceOf(preview, "Geschäftskonto")).isEqualTo(Money.ofCents(-28_001));
        assertThat(preview.accounts())
                .filteredOn(a -> a.name().equals("Altes Girokonto"))
                .singleElement()
                .satisfies(a -> {
                    assertThat(a.closedOn()).isEqualTo(LocalDate.of(2025, 2, 28));
                    assertThat(a.balanceAtClose()).isEqualTo(Money.ofCents(0));
                });

        assertDatabaseEmpty();
    }

    @Test
    void closedAccountNotAtZeroBlocksTheImport() {
        ImportBatch batch = service.analyze(csv, FEBRUARY, yaml);

        assertThat(batch.state()).isEqualTo(State.BLOCKED);
        assertThat(batch.preview().problems()).singleElement().satisfies(p -> {
            assertThat(p.type()).isEqualTo(Type.LEDGER_RULE);
            assertThat(p.message()).contains("Altes Girokonto", "Schließen geht nur bei 0,00 €");
        });
        assertDatabaseEmpty();
        assertThatThrownBy(() -> service.commit(batch.id())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void fileProblemsBlockWithoutTouchingTheDatabase() {
        ImportBatch batch = service.analyze(csv, FEBRUARY, "version: 2\n".getBytes(StandardCharsets.UTF_8));

        assertThat(batch.state()).isEqualTo(State.BLOCKED);
        assertThat(batch.preview().problems()).extracting(ImportProblem::type).containsOnly(Type.FILE);
        assertDatabaseEmpty();
    }

    @Test
    void unmappedNamesBlockWithPasteReadyYaml() {
        String withoutCafe = new String(yaml, StandardCharsets.UTF_8)
                .replace(
                        "  - source: { type: \"Exp.\", category: Restaurant, subcategory: Café }\n"
                                + "    target: Ausgabe/Essen & Trinken/Café\n",
                        "");

        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, withoutCafe.getBytes(StandardCharsets.UTF_8));

        assertThat(batch.state()).isEqualTo(State.BLOCKED);
        assertThat(batch.preview().unmappedYaml()).contains("Café");
    }

    // --- commit (FR-IMP-3, QA-2) -------------------------------------------------------------------------------------

    @Test
    void commitWritesEverythingWithLineageForEveryLine() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);

        ImportBatch committed = service.commit(batch.id());

        assertThat(committed.state()).isEqualTo(State.COMMITTED);
        assertThat(committed.preview().accounts()).isEqualTo(batch.preview().accounts());
        assertThat(dsl.fetchCount(ACCOUNT)).isEqualTo(6);
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(28); // 31 lines - 3 second transfer halves
        // S-2.1: every data line exactly once, each pointing to its booking
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isEqualTo(31);
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW, IMPORT_SOURCE_ROW.BOOKING_ID.isNull()))
                .isZero();
        List<Long> transferHalves = dsl.select(IMPORT_SOURCE_ROW.BOOKING_ID)
                .from(IMPORT_SOURCE_ROW)
                .where(IMPORT_SOURCE_ROW.LINE_NO.in(7, 8))
                .fetch(IMPORT_SOURCE_ROW.BOOKING_ID);
        assertThat(Set.copyOf(transferHalves)).hasSize(1);
        assertThat(dsl.fetchValue(ACCOUNT.CLOSED_ON, ACCOUNT.NAME.eq("Altes Girokonto")))
                .isEqualTo(LocalDate.of(2025, 2, 28));
        // ADR-0013: the import is recorded, the file's mappings now live in the database
        assertThat(service.runs()).singleElement().satisfies(run -> {
            assertThat(run.fileName()).isEqualTo(FEBRUARY);
            assertThat(run.firstImport()).isTrue();
            assertThat(run.incomplete()).isFalse();
            assertThat(run.dataLines()).isEqualTo(31);
            assertThat(run.remainingLines()).isEqualTo(31);
        });
        assertThat(dsl.fetchCount(IMPORT_ACCOUNT_MAPPING)).isEqualTo(6);
        assertThat(dsl.fetchCount(IMPORT_CATEGORY_MAPPING)).isEqualTo(19);
    }

    @Test
    void archivedCategoriesKeepTheirHistoricalBookings() {
        service.commit(service.analyze(balancedCsv, FEBRUARY, yaml).id());

        assertThat(dsl.fetchValue(CATEGORY.ARCHIVED, CATEGORY.NAME.eq("Einkaufen (alt)")))
                .isTrue();
        assertThat(dsl.fetchValue(CATEGORY.ARCHIVED, CATEGORY.NAME.eq("Zeitschrift")))
                .isTrue();
        assertThat(dsl.fetchValue(CATEGORY.ARCHIVED, CATEGORY.NAME.eq("Café"))).isFalse();
        assertThat(dsl.fetchCount(
                        BOOKING,
                        BOOKING.CATEGORY_ID.eq(
                                dsl.select(CATEGORY.ID).from(CATEGORY).where(CATEGORY.NAME.eq("Einkaufen (alt)")))))
                .isEqualTo(1);
    }

    @Test
    void ignoredLinesAreRecordedWithTheirReason() {
        String salary = "28.02.2025, 09:12:44;Girokonto;Gehalt;Arbeitgeber A;;2850,40;Income;;;2850,40;EUR;2850,40";
        String ignoring = new String(yaml, StandardCharsets.UTF_8)
                .replace("ignore: []\n", "ignore:\n  - raw: \"" + salary + "\"\n    reason: Testeintrag\n");

        ImportBatch batch =
                service.commit(service.analyze(balancedCsv, FEBRUARY, ignoring.getBytes(StandardCharsets.UTF_8))
                        .id());

        assertThat(batch.state()).isEqualTo(State.COMMITTED);
        assertThat(batch.preview().ignored()).isEqualTo(1);
        assertThat(dsl.fetchValue(IMPORT_SOURCE_ROW.REJECTION_REASON, IMPORT_SOURCE_ROW.LINE_NO.eq(3)))
                .isEqualTo("ignored: Testeintrag");
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isEqualTo(31);
    }

    @Test
    void confirmingTwiceWritesOnce() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);

        service.commit(batch.id());
        ImportBatch again = service.commit(batch.id());

        assertThat(again.state()).isEqualTo(State.COMMITTED);
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(28);
    }

    @Test
    void secondImportIsBlockedAsAWhole() {
        service.commit(service.analyze(balancedCsv, FEBRUARY, yaml).id());

        ImportBatch second = service.analyze(balancedCsv, FEBRUARY, yaml);

        assertThat(second.state()).isEqualTo(State.BLOCKED);
        assertThat(second.preview().problems()).extracting(ImportProblem::type).containsExactly(Type.LEDGER_NOT_EMPTY);
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(28);
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isEqualTo(31);
    }

    @Test
    void ledgerChangedAfterAnalysisFailsTheCommitAndWritesNothing() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);
        dsl.execute("INSERT INTO account (name, kind, scope, is_top_level) VALUES ('Neu', 'cash', 'private', true)");

        ImportBatch failed = service.commit(batch.id());

        assertThat(failed.state()).isEqualTo(State.FAILED);
        assertThat(failed.failure()).contains("nothing was written");
        assertThat(dsl.fetchCount(ACCOUNT)).isEqualTo(1);
        assertThat(dsl.fetchCount(BOOKING)).isZero();
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isZero();
    }

    @Test
    void failedBatchCanBeRetriedOnceTheCauseIsGone() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);
        dsl.execute("INSERT INTO account (name, kind, scope, is_top_level) VALUES ('Neu', 'cash', 'private', true)");
        assertThat(service.commit(batch.id()).state()).isEqualTo(State.FAILED);

        dsl.execute("TRUNCATE account RESTART IDENTITY CASCADE");
        ImportBatch retried = service.commit(batch.id());

        assertThat(retried.state()).isEqualTo(State.COMMITTED);
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(28);
    }

    @Test
    void failedBatchCanBeDiscarded() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);
        dsl.execute("INSERT INTO account (name, kind, scope, is_top_level) VALUES ('Neu', 'cash', 'private', true)");
        service.commit(batch.id());

        assertThat(service.discard(batch.id()).state()).isEqualTo(State.DISCARDED);
        assertThatThrownBy(() -> service.commit(batch.id())).isInstanceOf(IllegalStateException.class);
    }

    // --- discard and expiry (FR-IMP-4) -------------------------------------------------------------------------------

    @Test
    void discardedBatchCanNotBeCommitted() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);

        assertThat(service.discard(batch.id()).state()).isEqualTo(State.DISCARDED);
        assertThatThrownBy(() -> service.commit(batch.id())).isInstanceOf(IllegalStateException.class);
        assertDatabaseEmpty();
    }

    @Test
    void newUploadReplacesTheCurrentBatch() {
        ImportBatch first = service.analyze(balancedCsv, FEBRUARY, yaml);
        service.analyze(balancedCsv, FEBRUARY, yaml);

        assertThatThrownBy(() -> service.commit(first.id())).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(() -> service.commit(UUID.randomUUID())).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void unconfirmedBatchExpires() {
        ImportBatch batch = service.analyze(balancedCsv, FEBRUARY, yaml);

        clock.advance(MigrationService.EXPIRY.plus(Duration.ofSeconds(1)));

        assertThat(service.current())
                .hasValueSatisfying(b -> assertThat(b.state()).isEqualTo(State.DISCARDED));
        assertThatThrownBy(() -> service.commit(batch.id())).isInstanceOf(IllegalStateException.class);
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private void assertDatabaseEmpty() {
        assertThat(dsl.fetchCount(ACCOUNT)).isZero();
        assertThat(dsl.fetchCount(CATEGORY)).isZero();
        assertThat(dsl.fetchCount(BOOKING)).isZero();
        assertThat(dsl.fetchCount(IMPORT_SOURCE_ROW)).isZero();
    }

    private static Money balanceOf(Preview preview, String account) {
        return preview.accounts().stream()
                .filter(a -> a.name().equals(account))
                .findFirst()
                .orElseThrow()
                .balance();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Clocks {

        @Bean
        MutableClock clock() {
            return new MutableClock();
        }
    }

    /** A clock tests can move forward. */
    static final class MutableClock extends Clock {

        private Instant now = Instant.parse("2026-11-15T10:00:00Z");

        synchronized void advance(Duration duration) {
            now = now.plus(duration);
        }

        synchronized void set(Instant instant) {
            now = instant;
        }

        @Override
        public synchronized Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
