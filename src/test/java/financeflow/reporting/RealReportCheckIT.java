package financeflow.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import financeflow.PostgresTestConfiguration;
import financeflow.migration.ImportBatch;
import financeflow.migration.MigrationService;
import financeflow.reporting.YearReport.Group;
import financeflow.reporting.YearReport.MainCategory;
import financeflow.reporting.YearReport.Row;
import financeflow.shared.Money;
import financeflow.shared.MoneyFormat;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Local check, never in CI: migrates the real export into a throwaway PostgreSQL and writes the income and expenses
 * views of one year to the git-ignored {@code docs/private/report-<year>.txt}, to compare a month with Excel (WP-25).
 *
 * <pre>
 * MM_EXPORT=/path/to/CASHBOOK_….csv MM_MIGRATION_FILE=docs/private/migration.yaml REPORT_YEAR=2025 \
 * ./mvnw verify -Dit.test=RealReportCheckIT -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * <p>Prints counts only (personal data). Test code may use the migration module; the module rules apply to main code.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
@EnabledIfEnvironmentVariable(named = "MM_EXPORT", matches = ".+")
@EnabledIfEnvironmentVariable(named = "MM_MIGRATION_FILE", matches = ".+")
class RealReportCheckIT {

    @Autowired
    private MigrationService migration;

    @Autowired
    private IncomeExpenseReport report;

    @Autowired
    private DSLContext dsl;

    @Test
    void writeYearReport() throws IOException {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        ImportBatch batch = migration.analyze(
                Files.readAllBytes(Path.of(System.getenv("MM_EXPORT"))),
                Path.of(System.getenv("MM_EXPORT")).getFileName().toString(),
                Files.readAllBytes(Path.of(System.getenv("MM_MIGRATION_FILE"))));
        assertThat(batch.preview().problems()).as("migration problems").isEmpty();
        assertThat(migration.commit(batch.id()).state()).isEqualTo(ImportBatch.State.COMMITTED);

        String yearEnv = System.getenv("REPORT_YEAR");
        int year = yearEnv == null || yearEnv.isBlank() ? 2025 : Integer.parseInt(yearEnv);
        StringBuilder out = new StringBuilder();
        for (Scope scope : Scope.values()) {
            for (ReportKind kind : ReportKind.values()) {
                write(out, report.year(kind, scope, year));
            }
        }
        Path file = Path.of("docs/private/report-" + year + ".txt");
        Files.createDirectories(file.getParent());
        Files.writeString(file, out, StandardCharsets.UTF_8);
        System.out.printf("Report %d: years with data %s -> %s%n", year, report.years(Scope.PRIVATE), file);
    }

    private static void write(StringBuilder out, YearReport y) {
        out.append("\n=== ")
                .append(y.kind())
                .append(' ')
                .append(y.scope())
                .append(' ')
                .append(y.year())
                .append('\n');
        out.append(String.format("%-36s", ""));
        for (int m = 1; m <= 12; m++) {
            out.append(String.format("%13s", String.format("%02d", m)));
        }
        out.append(String.format("%14s%n", "Jahr"));
        for (Group g : y.groups()) {
            for (MainCategory m : g.mains()) {
                line(out, m.name() + (m.archived() ? " (archiviert)" : ""), m.subtotal());
                for (Row r : m.rows()) {
                    line(out, "  " + (r.isMainItself() ? "(ohne Unterkategorie)" : r.name()), r.amounts());
                }
            }
            if (g.costType() != null) {
                line(out, "Summe " + g.costType(), g.subtotal());
            }
            out.append('\n');
        }
        line(out, "GESAMT", y.total());
    }

    private static void line(StringBuilder out, String label, Amounts amounts) {
        out.append(String.format("%-36.36s", label));
        for (Money month : amounts.months()) {
            out.append(String.format(
                    "%13s", month.isZero() ? "·" : MoneyFormat.format(month).replace(' ', ' ')));
        }
        out.append(String.format("%14s%n", MoneyFormat.format(amounts.year()).replace(' ', ' ')));
    }
}
