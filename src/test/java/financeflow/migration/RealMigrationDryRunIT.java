package financeflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.PostgresTestConfiguration;
import financeflow.shared.MoneyFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Local check, never in CI: dry run of the real export with the real migration file in a throwaway PostgreSQL.
 *
 * <pre>
 * MM_EXPORT=/path/to/CASHBOOK_….csv MM_MIGRATION_FILE=docs/private/migration.yaml \
 * ./mvnw verify -Dit.test=RealMigrationDryRunIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * <p>Prints counts only (personal data, CSV spec Q-2). Balances per account and all problems go to the git-ignored
 * {@code docs/private/migration-preview.txt}, to compare with Money Manager (S-2.2).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@EnabledIfEnvironmentVariable(named = "MM_EXPORT", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MM_MIGRATION_FILE", matches = ".+")
class RealMigrationDryRunIT {

    private static final Path REPORT = Path.of("docs/private/migration-preview.txt");

    @Autowired
    private MigrationService service;

    @Autowired
    private DSLContext dsl;

    @Test
    void dryRun() throws IOException {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        byte[] csv = Files.readAllBytes(Path.of(System.getenv("MM_EXPORT")));
        byte[] file = Files.readAllBytes(Path.of(System.getenv("MM_MIGRATION_FILE")));

        ImportBatch batch = service.analyze(
                csv, Path.of(System.getenv("MM_EXPORT")).getFileName().toString(), file);
        Preview p = batch.preview();

        StringBuilder report = new StringBuilder()
                .append("Dry run ")
                .append(LocalDate.now())
                .append(": ")
                .append(batch.state())
                .append("\n\n");
        report.append(counts(p)).append("\n\nAccounts:\n");
        p.accounts()
                .forEach(a -> report.append(String.format(
                        "  %-30s %15s%s%n",
                        a.name(),
                        MoneyFormat.format(a.balance()),
                        a.closedOn() == null
                                ? ""
                                : "   closed " + a.closedOn() + " at " + MoneyFormat.format(a.balanceAtClose()))));
        if (p.hasProblems()) {
            report.append("\nProblems:\n");
            p.problems().forEach(problem -> report.append("  ").append(problem).append('\n'));
        }
        if (!p.unmappedYaml().isEmpty()) {
            report.append("\nUnmapped:\n").append(p.unmappedYaml());
        }
        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);

        System.out.printf(
                "Dry run: %s, %s, %d accounts, %d problems -> %s%n",
                batch.state(), counts(p), p.accounts().size(), p.problems().size(), REPORT);
        assertThat(dsl.fetchCount(dsl.selectFrom("booking")))
                .as("a dry run writes nothing")
                .isZero();
        assertThat(p.problems()).as("problems, see " + REPORT).isEmpty();
    }

    private static String counts(Preview p) {
        long lines = p.income() + p.expenses() + 2 * p.transfers() + p.corrections() + p.ignored();
        return String.format(
                "%d lines = %d income + %d expenses + 2 × %d transfers + %d corrections + %d ignored (= %d)",
                p.dataLines(), p.income(), p.expenses(), p.transfers(), p.corrections(), p.ignored(), lines);
    }
}
