package financeflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Every DB-enforced invariant from docs/diagrams/er-mvp.md (A1-A7, C1-C6, B1-B6, I1-I4) against a real PostgreSQL.
 *
 * <p>Failures are asserted by constraint name, so a test can't pass because some other constraint fired. Each test runs
 * in its own transaction that is rolled back afterwards.
 */
@Testcontainers(disabledWithoutDocker = true)
class SchemaConstraintsIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:18.6-alpine"));

    private Connection db;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .load()
                .migrate();
    }

    @BeforeEach
    void begin() throws SQLException {
        db = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        db.setAutoCommit(false);
    }

    @AfterEach
    void rollback() throws SQLException {
        db.rollback();
        db.close();
    }

    // --- account -----------------------------------------------------------------------------------------------------

    @Test
    void a1_accountNameMustNotBeEmpty() {
        assertViolates("account_name_length", () -> account("", "private"));
    }

    @Test
    void a1_accountNameMayHave60Chars() {
        assertThatCode(() -> account("x".repeat(60), "private")).doesNotThrowAnyException();
    }

    @Test
    void a1_accountNameMustNotBeTooLong() {
        assertViolates("account_name_length", () -> account("x".repeat(61), "private"));
    }

    @Test
    void a1_accountNamesAreUniqueCaseInsensitive() throws SQLException {
        account("Giro", "private");
        assertViolates("account_name_unique", () -> account("GIRO", "business"));
    }

    @Test
    void a1_closedAccountsKeepTheirNameReserved() throws SQLException {
        long giro = account("Giro", "private");
        update("UPDATE account SET closed_on = DATE '2026-01-31' WHERE id = ?", giro);
        assertViolates("account_name_unique", () -> account("Giro", "private"));
    }

    @Test
    void a2_accountKindMustBeKnown() {
        assertViolates(
                "account_kind_valid",
                () -> insert(
                        "INSERT INTO account (name, kind, scope, is_top_level) VALUES ('X', 'credit', 'private', true)"));
    }

    @Test
    void a2_accountScopeMustBeKnown() {
        assertViolates("account_scope_valid", () -> account("X", "shared"));
    }

    @Test
    void a3_topLevelFlagMustMatchMissingParent() {
        assertViolates(
                "account_top_level_iff_no_parent",
                () -> insert(
                        "INSERT INTO account (name, kind, scope, is_top_level) VALUES ('X', 'checking', 'private', false)"));
    }

    @Test
    void a4_subAccountOfSubAccountIsRejected() throws SQLException {
        long giro = account("Giro", "private");
        long sub = subAccount("Notgroschen", "private", giro);
        assertViolates("account_parent_fk", () -> subAccount("Urlaub", "private", sub));
    }

    @Test
    void a4_parentIsTopMustNotBeFalse() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "account_parent_is_top",
                () -> insert(
                        "INSERT INTO account (name, kind, scope, parent_id, is_top_level, parent_is_top)"
                                + " VALUES ('X', 'savings', 'private', ?, false, false)",
                        giro));
    }

    @Test
    void a4_parentIsTopMustBeSetExactlyWithParent() {
        assertViolates(
                "account_parent_is_top_iff_parent",
                () -> insert("INSERT INTO account (name, kind, scope, is_top_level, parent_is_top)"
                        + " VALUES ('X', 'checking', 'private', true, true)"));
    }

    @Test
    void a5_subAccountWithOtherScopeIsRejected() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates("account_parent_fk", () -> subAccount("Firma", "business", giro));
    }

    @Test
    void a5_subAccountCannotChangeItsScopeAlone() throws SQLException {
        long giro = account("Giro", "private");
        long sub = subAccount("Notgroschen", "private", giro);
        assertViolates("account_parent_fk", () -> update("UPDATE account SET scope = 'business' WHERE id = ?", sub));
    }

    @Test
    void a5_parentScopeCascadesToSubAccounts() throws SQLException {
        long giro = account("Giro", "private");
        long sub = subAccount("Notgroschen", "private", giro);

        update("UPDATE account SET scope = 'business' WHERE id = ?", giro);

        assertThat(queryString("SELECT scope FROM account WHERE id = ?", sub)).isEqualTo("business");
    }

    @Test
    void a6_parentWithChildrenCannotBecomeSubAccount() throws SQLException {
        long giro = account("Giro", "private");
        subAccount("Notgroschen", "private", giro);
        long other = account("Bar", "private");
        assertViolates(
                "account_parent_is_top",
                () -> update(
                        "UPDATE account SET parent_id = ?, is_top_level = false, parent_is_top = true WHERE id = ?",
                        other,
                        giro));
    }

    @Test
    void parentAccountWithChildrenCannotBeDeleted() throws SQLException {
        long giro = account("Giro", "private");
        subAccount("Notgroschen", "private", giro);
        assertViolates("account_parent_fk", () -> update("DELETE FROM account WHERE id = ?", giro));
    }

    @Test
    void accountWithBookingsCannotBeDeleted() throws SQLException {
        long giro = account("Giro", "private");
        expense(giro, mainCategory("Wohnen", "expense"));
        assertViolates("booking_account_fk", () -> update("DELETE FROM account WHERE id = ?", giro));
    }

    // --- category ----------------------------------------------------------------------------------------------------

    @Test
    void c1_categoryNameMustNotBeEmpty() {
        assertViolates("category_name_length", () -> mainCategory("", "income"));
    }

    @Test
    void c1_mainCategoryNamesAreUniquePerKindCaseInsensitive() throws SQLException {
        mainCategory("Wohnen", "expense");
        assertViolates("category_sibling_name_unique", () -> mainCategory("wohnen", "expense"));
    }

    @Test
    void c1_sameNameIsAllowedForOtherKindOrOtherParent() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        long auto = mainCategory("Auto", "expense");
        subCategory("Sonstiges", "expense", wohnen);

        assertThatCode(() -> {
                    mainCategory("Wohnen", "income");
                    subCategory("Sonstiges", "expense", auto);
                })
                .doesNotThrowAnyException();
    }

    @Test
    void c1_subCategoryNamesAreUniqueAmongSiblings() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        subCategory("Miete", "expense", wohnen);
        assertViolates("category_sibling_name_unique", () -> subCategory("MIETE", "expense", wohnen));
    }

    @Test
    void c2_categoryKindMustBeKnown() {
        assertViolates(
                "category_kind_valid",
                () -> insert("INSERT INTO category (name, kind, is_main) VALUES ('X', 'transfer', true)"));
    }

    @Test
    void c3_subCategoryOfSubCategoryIsRejected() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        long miete = subCategory("Miete", "expense", wohnen);
        assertViolates("category_parent_fk", () -> subCategory("Kaution", "expense", miete));
    }

    @Test
    void c3_subCategoryWithOtherKindIsRejected() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates("category_parent_fk", () -> subCategory("Untermiete", "income", wohnen));
    }

    @Test
    void c3_parentKindCascadesToSubCategories() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        long miete = subCategory("Miete", "expense", wohnen);

        update("UPDATE category SET kind = 'income', cost_type = NULL WHERE id = ?", wohnen);

        assertThat(queryString("SELECT kind FROM category WHERE id = ?", miete)).isEqualTo("income");
    }

    @Test
    void c3_parentWithChildrenCannotBecomeSubCategory() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        subCategory("Miete", "expense", wohnen);
        long auto = mainCategory("Auto", "expense");
        assertViolates(
                "category_parent_is_main",
                () -> update(
                        "UPDATE category SET parent_id = ?, is_main = false, parent_is_main = true, cost_type = NULL"
                                + " WHERE id = ?",
                        auto,
                        wohnen));
    }

    @Test
    void c4_expenseMainCategoryNeedsCostType() {
        assertViolates(
                "category_cost_type_iff_expense_main",
                () -> insert("INSERT INTO category (name, kind, is_main) VALUES ('Wohnen', 'expense', true)"));
    }

    @Test
    void c4_incomeCategoryMustNotHaveCostType() {
        assertViolates(
                "category_cost_type_iff_expense_main",
                () -> insert("INSERT INTO category (name, kind, is_main, cost_type)"
                        + " VALUES ('Gehalt', 'income', true, 'fixed')"));
    }

    @Test
    void c4_subCategoryMustNotHaveCostType() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates(
                "category_cost_type_iff_expense_main",
                () -> insert(
                        "INSERT INTO category (name, kind, parent_id, is_main, parent_is_main, cost_type)"
                                + " VALUES ('Miete', 'expense', ?, false, true, 'fixed')",
                        wohnen));
    }

    @Test
    void c4_costTypeMustBeKnown() {
        assertViolates(
                "category_cost_type_valid",
                () -> insert("INSERT INTO category (name, kind, is_main, cost_type)"
                        + " VALUES ('Wohnen', 'expense', true, 'monthly')"));
    }

    @Test
    void c6_categoryWithBookingsCannotBeDeleted() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        expense(account("Giro", "private"), wohnen);
        assertViolates("booking_category_kind_fk", () -> update("DELETE FROM category WHERE id = ?", wohnen));
    }

    // --- booking -----------------------------------------------------------------------------------------------------

    @Test
    void b1_bookingKindMustBeKnown() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "booking_kind_valid",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id)"
                                + " VALUES ('refund', DATE '2026-01-01', 100, ?)",
                        giro));
    }

    @Test
    void b1_amountMustBePositive() throws SQLException {
        long giro = account("Giro", "private");
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates(
                "booking_amount_positive",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, category_id)"
                                + " VALUES ('expense', DATE '2026-01-01', 0, ?, ?)",
                        giro,
                        wohnen));
    }

    @Test
    void b2_transferNeedsTarget() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "booking_target_iff_transfer",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id)"
                                + " VALUES ('transfer', DATE '2026-01-01', 100, ?)",
                        giro));
    }

    @Test
    void b2_onlyTransfersHaveTarget() throws SQLException {
        long giro = account("Giro", "private");
        long bar = account("Bar", "private");
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates(
                "booking_target_iff_transfer",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id, category_id)"
                                + " VALUES ('expense', DATE '2026-01-01', 100, ?, ?, ?)",
                        giro,
                        bar,
                        wohnen));
    }

    @Test
    void b2_transferTargetMustDifferFromSource() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates("booking_target_differs", () -> transfer(giro, giro));
    }

    @Test
    void b2_validTransferIsAccepted() throws SQLException {
        long giro = account("Giro", "private");
        long bar = account("Bar", "private");
        assertThatCode(() -> transfer(giro, bar)).doesNotThrowAnyException();
    }

    @Test
    void b3_incomeAndExpenseNeedCategory() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "booking_category_iff_income_expense",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id)"
                                + " VALUES ('income', DATE '2026-01-01', 100, ?)",
                        giro));
    }

    @Test
    void b3_transferMustNotHaveCategory() throws SQLException {
        long giro = account("Giro", "private");
        long bar = account("Bar", "private");
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates(
                "booking_category_iff_income_expense",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id, category_id)"
                                + " VALUES ('transfer', DATE '2026-01-01', 100, ?, ?, ?)",
                        giro,
                        bar,
                        wohnen));
    }

    @Test
    void b4_correctionNeedsDirection() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "booking_direction_iff_correction",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id)"
                                + " VALUES ('correction', DATE '2026-01-01', 100, ?)",
                        giro));
    }

    @Test
    void b4_onlyCorrectionsHaveDirection() throws SQLException {
        long giro = account("Giro", "private");
        long wohnen = mainCategory("Wohnen", "expense");
        assertViolates(
                "booking_direction_iff_correction",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, category_id, direction)"
                                + " VALUES ('expense', DATE '2026-01-01', 100, ?, ?, 'decrease')",
                        giro,
                        wohnen));
    }

    @Test
    void b4_directionMustBeKnown() throws SQLException {
        long giro = account("Giro", "private");
        assertViolates(
                "booking_direction_valid",
                () -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, direction)"
                                + " VALUES ('correction', DATE '2026-01-01', 100, ?, 'up')",
                        giro));
    }

    @Test
    void b4_validCorrectionIsAccepted() throws SQLException {
        long giro = account("Giro", "private");
        assertThatCode(() -> insert(
                        "INSERT INTO booking (kind, booking_date, amount, account_id, direction)"
                                + " VALUES ('correction', DATE '2026-01-01', 100, ?, 'increase')",
                        giro))
                .doesNotThrowAnyException();
    }

    @Test
    void b5_expenseOnIncomeCategoryIsRejected() throws SQLException {
        long giro = account("Giro", "private");
        long gehalt = mainCategory("Gehalt", "income");
        assertViolates("booking_category_kind_fk", () -> expense(giro, gehalt));
    }

    @Test
    void b5_expenseOnExpenseSubCategoryIsAccepted() throws SQLException {
        long giro = account("Giro", "private");
        long miete = subCategory("Miete", "expense", mainCategory("Wohnen", "expense"));
        assertThatCode(() -> expense(giro, miete)).doesNotThrowAnyException();
    }

    @Test
    void b5_categoryWithBookingsCannotChangeKind() throws SQLException {
        long wohnen = mainCategory("Wohnen", "expense");
        expense(account("Giro", "private"), wohnen);
        assertViolates(
                "booking_category_kind_fk",
                () -> update("UPDATE category SET kind = 'income', cost_type = NULL WHERE id = ?", wohnen));
    }

    @Test
    void b6_noteMustNotBeEmpty() throws SQLException {
        long id = expense(account("Giro", "private"), mainCategory("Wohnen", "expense"));
        assertViolates("booking_note_length", () -> update("UPDATE booking SET note = '' WHERE id = ?", id));
    }

    @Test
    void b6_noteMustNotBeTooLong() throws SQLException {
        long id = expense(account("Giro", "private"), mainCategory("Wohnen", "expense"));
        assertViolates(
                "booking_note_length", () -> update("UPDATE booking SET note = ? WHERE id = ?", "x".repeat(201), id));
    }

    @Test
    void b6_descriptionMustNotBeTooLong() throws SQLException {
        long id = expense(account("Giro", "private"), mainCategory("Wohnen", "expense"));
        assertViolates(
                "booking_description_length",
                () -> update("UPDATE booking SET description = ? WHERE id = ?", "x".repeat(2001), id));
    }

    // --- import_source_row (lineage per import, WP-52)
    // ----------------------------------------------------------------

    @Test
    void i1_eachLineIsRecordedOnce() throws SQLException {
        long run = importRun();
        insert(
                "INSERT INTO import_source_row (import_run_id, line_no, raw_line, rejection_reason)"
                        + " VALUES (?, 2, 'a', 'bad date')",
                run);
        assertViolates(
                "import_source_row_pkey",
                () -> insert(
                        "INSERT INTO import_source_row (import_run_id, line_no, raw_line, rejection_reason)"
                                + " VALUES (?, 2, 'b', 'bad date')",
                        run));
    }

    @Test
    void i2_lineMustBeBookedOrRejected() throws SQLException {
        long run = importRun();
        assertViolates(
                "import_source_row_booked_xor_rejected",
                () -> insert(
                        "INSERT INTO import_source_row (import_run_id, line_no, raw_line) VALUES (?, 2, 'a')", run));
    }

    @Test
    void i2_lineMustNotBeBookedAndRejected() throws SQLException {
        long run = importRun();
        long booking = expense(account("Giro", "private"), mainCategory("Wohnen", "expense"));
        assertViolates(
                "import_source_row_booked_xor_rejected",
                () -> insert(
                        "INSERT INTO import_source_row (import_run_id, line_no, raw_line, booking_id, rejection_reason)"
                                + " VALUES (?, 2, 'a', ?, 'bad date')",
                        run,
                        booking));
    }

    @Test
    void i3_transferMayComeFromTwoLines() throws SQLException {
        long run = importRun();
        long transfer = transfer(account("Giro", "private"), account("Bar", "private"));
        assertThatCode(() -> {
                    insert(
                            "INSERT INTO import_source_row (import_run_id, line_no, raw_line, booking_id)"
                                    + " VALUES (?, 2, 'out', ?)",
                            run,
                            transfer);
                    insert(
                            "INSERT INTO import_source_row (import_run_id, line_no, raw_line, booking_id)"
                                    + " VALUES (?, 3, 'in', ?)",
                            run,
                            transfer);
                })
                .doesNotThrowAnyException();
    }

    @Test
    void i4_deletingMigratedBookingRemovesItsLineage() throws SQLException {
        long run = importRun();
        long booking = expense(account("Giro", "private"), mainCategory("Wohnen", "expense"));
        insert(
                "INSERT INTO import_source_row (import_run_id, line_no, raw_line, booking_id) VALUES (?, 2, 'a', ?)",
                run,
                booking);

        update("DELETE FROM booking WHERE id = ?", booking);

        assertThat(queryString("SELECT count(*)::text FROM import_source_row")).isEqualTo("0");
    }

    private long importRun() throws SQLException {
        return insert("INSERT INTO import_run (file_name, period_from, period_to, incomplete, first_import, data_lines,"
                + " income, expenses, transfers, corrections, ignored, replaced)"
                + " VALUES ('CASHBOOK_2026-11-01~2026-11-30.csv', DATE '2026-11-01', DATE '2026-11-30', false, false,"
                + " 0, 0, 0, 0, 0, 0, 0)");
    }

    // --- technical columns -------------------------------------------------------------------------------------------

    @Test
    void updatedAtIsSetByTrigger() throws SQLException {
        long giro = account("Giro", "private");

        // The trigger overrides whatever the statement sets
        update("UPDATE account SET name = 'Girokonto', updated_at = TIMESTAMPTZ '2000-01-01' WHERE id = ?", giro);

        assertThat(queryString("SELECT (updated_at > TIMESTAMPTZ '2000-01-01')::text FROM account WHERE id = ?", giro))
                .isEqualTo("true");
    }

    // --- fixtures ----------------------------------------------------------------------------------------------------

    private long account(String name, String scope) throws SQLException {
        return insert(
                "INSERT INTO account (name, kind, scope, is_top_level) VALUES (?, 'checking', ?, true)", name, scope);
    }

    private long subAccount(String name, String scope, long parentId) throws SQLException {
        return insert(
                "INSERT INTO account (name, kind, scope, parent_id, is_top_level, parent_is_top)"
                        + " VALUES (?, 'savings', ?, ?, false, true)",
                name,
                scope,
                parentId);
    }

    private long mainCategory(String name, String kind) throws SQLException {
        String costType = kind.equals("expense") ? "variable" : null;
        return insert(
                "INSERT INTO category (name, kind, is_main, cost_type) VALUES (?, ?, true, ?)", name, kind, costType);
    }

    private long subCategory(String name, String kind, long parentId) throws SQLException {
        return insert(
                "INSERT INTO category (name, kind, parent_id, is_main, parent_is_main) VALUES (?, ?, ?, false, true)",
                name,
                kind,
                parentId);
    }

    private long expense(long accountId, long categoryId) throws SQLException {
        return insert(
                "INSERT INTO booking (kind, booking_date, amount, account_id, category_id)"
                        + " VALUES ('expense', DATE '2026-01-01', 1999, ?, ?)",
                accountId,
                categoryId);
    }

    private long transfer(long fromAccountId, long toAccountId) throws SQLException {
        return insert(
                "INSERT INTO booking (kind, booking_date, amount, account_id, to_account_id)"
                        + " VALUES ('transfer', DATE '2026-01-01', 5000, ?, ?)",
                fromAccountId,
                toAccountId);
    }

    // --- JDBC helpers ------------------------------------------------------------------------------------------------

    /** Runs an INSERT and returns the generated id (0 for tables without one). */
    private long insert(String sql, Object... params) throws SQLException {
        try (PreparedStatement statement = prepare(sql, params)) {
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                return keys.next() && hasIdColumn(keys) ? keys.getLong("id") : 0;
            }
        }
    }

    private void update(String sql, Object... params) throws SQLException {
        try (PreparedStatement statement = prepare(sql, params)) {
            statement.executeUpdate();
        }
    }

    private String queryString(String sql, Object... params) throws SQLException {
        try (PreparedStatement statement = prepare(sql, params);
                ResultSet result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
            return result.getString(1);
        }
    }

    private PreparedStatement prepare(String sql, Object... params) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql, PreparedStatement.RETURN_GENERATED_KEYS);
        for (int i = 0; i < params.length; i++) {
            statement.setObject(i + 1, params[i]);
        }
        return statement;
    }

    private static boolean hasIdColumn(ResultSet keys) throws SQLException {
        for (int i = 1; i <= keys.getMetaData().getColumnCount(); i++) {
            if (keys.getMetaData().getColumnName(i).equals("id")) {
                return true;
            }
        }
        return false;
    }

    private static void assertViolates(String constraint, SqlAction action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        PSQLException.class,
                        e -> assertThat(e.getServerErrorMessage().getConstraint())
                                .as("violated constraint (%s)", e.getMessage())
                                .isEqualTo(constraint));
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }
}
