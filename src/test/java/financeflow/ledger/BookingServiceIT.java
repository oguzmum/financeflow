package financeflow.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.PostgresTestConfiguration;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.LedgerRuleViolation.Rule;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The booking use cases against a real PostgreSQL. No test transaction on purpose: every call commits or rolls back
 * like in production, so the tests also prove that a rejected write leaves nothing behind.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@Import(PostgresTestConfiguration.class)
class BookingServiceIT {

    private static final LocalDate JAN_10 = LocalDate.of(2026, 1, 10);
    private static final LocalDate JAN_20 = LocalDate.of(2026, 1, 20);
    private static final LocalDate JAN_31 = LocalDate.of(2026, 1, 31);
    private static final LocalDate FEB_01 = LocalDate.of(2026, 2, 1);

    @Autowired
    private BookingService service;

    @Autowired
    private DSLContext dsl;

    private long giro;
    private long bar;
    private long wohnen;
    private long gehalt;

    @BeforeEach
    void cleanDatabase() {
        dsl.execute(
                "TRUNCATE repayment_funding, repayment_plan, repayment_settings, holding_valuation_line, holding_valuation, holding_position, financing_occurrence, financing_balance_check, financing_extra_payment, financing_terms, financing, savings_plan_etf, standing_order_occurrence, standing_order_amount, standing_order, booking_history, import_source_row, import_run, import_account_mapping, import_category_mapping, import_ignore_rule, booking, wish_item, wishlist_settings, car_custom_value, car_custom_field, car_cost_item, car_candidate, car_comparison_settings, category, account RESTART IDENTITY");
        giro = account("Giro");
        bar = account("Bar");
        wohnen = category("Wohnen", "expense");
        gehalt = category("Gehalt", "income");
    }

    // --- create & balances (FR-TX-1, FR-TX-2, ADR-0002 §4) -----------------------------------------------------------

    @Test
    void incomeRaisesAndExpenseLowersTheBalance() {
        service.create(Booking.income(JAN_10, ct(250_000), giro, gehalt, "Gehalt Januar", null), key());
        service.create(Booking.expense(JAN_20, ct(80_000), giro, wohnen, "Miete", null), key());

        assertThat(service.balance(giro, JAN_31)).isEqualTo(ct(170_000));
        assertThat(service.balance(giro, JAN_10)).isEqualTo(ct(250_000));
    }

    @Test
    void transferMovesMoneyBetweenAccounts() {
        service.create(Booking.transfer(JAN_10, ct(5_000), giro, bar, "Abheben", null), key());

        assertThat(service.balance(giro, JAN_31)).isEqualTo(ct(-5_000));
        assertThat(service.balance(bar, JAN_31)).isEqualTo(ct(5_000));
    }

    @Test
    void correctionsMoveTheBalanceByTheirDirection() {
        service.create(Booking.correction(JAN_10, ct(300), bar, CorrectionDirection.INCREASE, null, null), key());
        service.create(Booking.correction(JAN_20, ct(100), bar, CorrectionDirection.DECREASE, null, null), key());

        assertThat(service.balance(bar, JAN_31)).isEqualTo(ct(200));
    }

    @Test
    void storedBookingReadsBackUnchanged() {
        Booking booking = Booking.expense(JAN_10, ct(614), giro, wohnen, "Kaffee ☕", "zwei Stück");
        long id = service.create(booking, key());

        assertThat(dsl.fetchValue("SELECT note FROM booking WHERE id = " + id)).isEqualTo("Kaffee ☕");
        assertThat(dsl.fetchValue("SELECT amount FROM booking WHERE id = " + id))
                .isEqualTo(614L);
    }

    // --- duplicate protection (QA-12) --------------------------------------------------------------------------------

    @Test
    void retryWithSameKeyReturnsTheSameBooking() {
        UUID key = key();
        Booking coffee = Booking.expense(JAN_10, ct(350), bar, wohnen, "Kaffee", null);

        long first = service.create(coffee, key);
        long retry = service.create(coffee, key);

        assertThat(retry).isEqualTo(first);
        assertThat(bookingCount()).isEqualTo(1);
    }

    @Test
    void twoCoffeesWithDifferentKeysAreTwoBookings() {
        Booking coffee = Booking.expense(JAN_10, ct(350), bar, wohnen, "Kaffee", null);

        service.create(coffee, key());
        service.create(coffee, key());

        assertThat(bookingCount()).isEqualTo(2); // CSV spec Q-7: identical bookings are real
    }

    @Test
    void sameKeyForDifferentContentIsRejected() {
        UUID key = key();
        service.create(Booking.expense(JAN_10, ct(350), bar, wohnen, "Kaffee", null), key);

        assertRule(
                Rule.CAPTURE_KEY_REUSED,
                () -> service.create(Booking.expense(JAN_10, ct(450), bar, wohnen, "Kaffee", null), key));
        assertThat(bookingCount()).isEqualTo(1);
    }

    // --- references --------------------------------------------------------------------------------------------------

    @Test
    void unknownAccountOrCategoryIsRejected() {
        assertRule(
                Rule.ACCOUNT_NOT_FOUND,
                () -> service.create(Booking.expense(JAN_10, ct(1), 999, wohnen, null, null), key()));
        assertRule(
                Rule.ACCOUNT_NOT_FOUND,
                () -> service.create(Booking.transfer(JAN_10, ct(1), giro, 999, null, null), key()));
        assertRule(
                Rule.CATEGORY_NOT_FOUND,
                () -> service.create(Booking.expense(JAN_10, ct(1), giro, 999, null, null), key()));
    }

    @Test
    void expenseOnIncomeCategoryIsRejected() {
        assertRule(
                Rule.CATEGORY_KIND_MISMATCH,
                () -> service.create(Booking.expense(JAN_10, ct(1), giro, gehalt, null, null), key()));
    }

    @Test
    void archivedCategoryCanOnlyBeKeptNotChosen() {
        long id = service.create(Booking.expense(JAN_10, ct(100), giro, wohnen, null, null), key());
        long auto = category("Auto", "expense");
        dsl.execute("UPDATE category SET archived = true WHERE id IN (" + wohnen + ", " + auto + ")");

        // new booking on an archived category: rejected
        assertRule(
                Rule.CATEGORY_ARCHIVED,
                () -> service.create(Booking.expense(JAN_20, ct(1), giro, wohnen, null, null), key()));
        // editing a booking that keeps its (now archived) category: fine
        service.edit(id, Booking.expense(JAN_10, ct(200), giro, wohnen, "korrigiert", null));
        // switching an existing booking to another archived category: rejected
        assertRule(
                Rule.CATEGORY_ARCHIVED,
                () -> service.edit(id, Booking.expense(JAN_10, ct(200), giro, auto, null, null)));
    }

    // --- edit & delete (FR-TX-3) -------------------------------------------------------------------------------------

    @Test
    void editReplacesContentAndCanChangeTheKind() {
        long id = service.create(Booking.expense(JAN_10, ct(5_000), giro, wohnen, null, null), key());

        // it was really cash taken out, not an expense
        service.edit(id, Booking.transfer(JAN_10, ct(5_000), giro, bar, "Abheben", null));

        assertThat(service.balance(bar, JAN_31)).isEqualTo(ct(5_000));
        assertThat(dsl.fetchValue("SELECT category_id FROM booking WHERE id = " + id))
                .isNull();
    }

    @Test
    void editKeepsTheCaptureKey() {
        UUID key = key();
        long id = service.create(Booking.expense(JAN_10, ct(350), bar, wohnen, null, null), key);

        service.edit(id, Booking.expense(JAN_10, ct(450), bar, wohnen, null, null));

        assertThat(dsl.fetchValue("SELECT capture_key FROM booking WHERE id = " + id))
                .isEqualTo(key);
    }

    @Test
    void deleteRemovesTheBooking() {
        long id = service.create(Booking.expense(JAN_10, ct(350), bar, wohnen, null, null), key());

        service.delete(id);

        assertThat(bookingCount()).isZero();
        assertThat(service.balance(bar, JAN_31)).isEqualTo(Money.ZERO);
    }

    @Test
    void unknownBookingIsRejected() {
        assertRule(
                Rule.BOOKING_NOT_FOUND,
                () -> service.edit(999, Booking.expense(JAN_10, ct(1), giro, wohnen, null, null)));
        assertRule(Rule.BOOKING_NOT_FOUND, () -> service.delete(999));
    }

    // --- history (QA-13) ---------------------------------------------------------------------------------------------

    @Test
    void editAndDeleteKeepThePreviousStateInTheHistory() {
        long id = service.create(Booking.expense(JAN_10, ct(350), bar, wohnen, "Kaffee", null), key());

        service.edit(id, Booking.expense(JAN_10, ct(450), bar, wohnen, "Kaffee", null));
        service.delete(id);

        var history = dsl.fetch(
                "SELECT operation, (old_row->>'amount')::bigint AS amount FROM booking_history"
                        + " WHERE booking_id = ? ORDER BY id",
                id);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("operation")).isEqualTo("update");
        assertThat(history.get(0).get("amount")).isEqualTo(350L); // the state before the edit
        assertThat(history.get(1).get("operation")).isEqualTo("delete");
        assertThat(history.get(1).get("amount")).isEqualTo(450L);
    }

    @Test
    void createWritesNoHistory() {
        service.create(Booking.expense(JAN_10, ct(350), bar, wohnen, null, null), key());

        assertThat(dsl.fetchCount(dsl.selectFrom("booking_history"))).isZero();
    }

    // --- closed accounts (ADR-0003 rules 13-14) ----------------------------------------------------------------------

    @Test
    void noBookingAfterTheClosingDate() {
        long cash = closedAccountWithHistory();

        assertRule(
                Rule.BOOKING_AFTER_ACCOUNT_CLOSED,
                () -> service.create(Booking.expense(FEB_01, ct(1), cash, wohnen, null, null), key()));
        assertRule(
                Rule.BOOKING_AFTER_ACCOUNT_CLOSED,
                () -> service.create(Booking.transfer(FEB_01, ct(1), giro, cash, null, null), key()));
    }

    @Test
    void newBookingBeforeTheClosingDateIsRejectedAndRolledBack() {
        long cash = closedAccountWithHistory();
        int before = bookingCount();

        // dated before closedOn, so it passes the date rule, but it would leave the closed account at -1 ct
        assertRule(
                Rule.CLOSED_ACCOUNT_BALANCE_CHANGED,
                () -> service.create(Booking.expense(JAN_20, ct(1), cash, wohnen, null, null), key()));

        assertThat(bookingCount()).isEqualTo(before); // the insert was rolled back
        assertThat(service.balance(cash, JAN_31)).isEqualTo(Money.ZERO);
    }

    @Test
    void editThatChangesAClosedAccountsBalanceIsRejected() {
        long cash = account("Kasse");
        long in = service.create(Booking.transfer(JAN_10, ct(1_000), giro, cash, null, null), key());
        long out = service.create(Booking.expense(JAN_20, ct(1_000), cash, wohnen, null, null), key());
        close(cash, JAN_31);

        assertRule(
                Rule.CLOSED_ACCOUNT_BALANCE_CHANGED,
                () -> service.edit(out, Booking.expense(JAN_20, ct(900), cash, wohnen, null, null)));
        // moving the booking away from the closed account touches it too (old side)
        assertRule(
                Rule.CLOSED_ACCOUNT_BALANCE_CHANGED,
                () -> service.edit(out, Booking.expense(JAN_20, ct(1_000), giro, wohnen, null, null)));
        assertRule(Rule.CLOSED_ACCOUNT_BALANCE_CHANGED, () -> service.delete(in));

        assertThat(dsl.fetchValue("SELECT amount FROM booking WHERE id = " + out))
                .isEqualTo(1_000L);
        assertThat(bookingCount()).isEqualTo(2);
    }

    @Test
    void editThatKeepsAClosedAccountAtZeroIsAllowed() {
        long cash = account("Kasse");
        service.create(Booking.transfer(JAN_10, ct(1_000), giro, cash, null, null), key());
        long out = service.create(Booking.expense(JAN_20, ct(1_000), cash, wohnen, null, null), key());
        close(cash, JAN_31);

        // fixing the note or the date (still before closing) doesn't change the balance
        service.edit(out, Booking.expense(JAN_10, ct(1_000), cash, wohnen, "Kassensturz", null));

        assertThat(dsl.fetchValue("SELECT note FROM booking WHERE id = " + out)).isEqualTo("Kassensturz");
    }

    // --- balance correction (FR-ACC-8) -------------------------------------------------------------------------------

    @Test
    void correctBalanceBooksTheDifference() {
        service.create(Booking.transfer(JAN_10, ct(5_000), giro, bar, null, null), key());

        // counted 42,50 € instead of 50,00 €
        long id = service.correctBalance(bar, JAN_20, ct(4_250), "Kassensturz", key())
                .orElseThrow();

        assertThat(service.balance(bar, JAN_31)).isEqualTo(ct(4_250));
        assertThat(dsl.fetchValue("SELECT direction FROM booking WHERE id = " + id))
                .isEqualTo("decrease");
        assertThat(dsl.fetchValue("SELECT amount FROM booking WHERE id = " + id))
                .isEqualTo(750L);
    }

    @Test
    void correctBalanceUpwards() {
        service.correctBalance(bar, JAN_20, ct(1_000), null, key());

        assertThat(service.balance(bar, JAN_31)).isEqualTo(ct(1_000));
    }

    @Test
    void correctBalanceBooksNothingWhenItMatches() {
        service.create(Booking.transfer(JAN_10, ct(5_000), giro, bar, null, null), key());

        assertThat(service.correctBalance(bar, JAN_20, ct(5_000), null, key())).isEmpty();
        assertThat(bookingCount()).isEqualTo(1);
    }

    @Test
    void correctBalanceOnlyCountsBookingsUpToItsDate() {
        service.create(Booking.transfer(JAN_10, ct(5_000), giro, bar, null, null), key());
        service.create(Booking.expense(JAN_31, ct(1_000), bar, wohnen, null, null), key());

        // on Jan 20 the cash was 50,00 €; the later expense doesn't count
        assertThat(service.correctBalance(bar, JAN_20, ct(5_000), null, key())).isEmpty();
    }

    // --- fixtures ----------------------------------------------------------------------------------------------------

    /** A cash account that got 10,00 € and spent them in January, closed on Jan 31 at balance 0. */
    private long closedAccountWithHistory() {
        long cash = account("Kasse");
        service.create(Booking.transfer(JAN_10, ct(1_000), giro, cash, null, null), key());
        service.create(Booking.expense(JAN_20, ct(1_000), cash, wohnen, null, null), key());
        close(cash, JAN_31);
        return cash;
    }

    private long account(String name) {
        return (Long) dsl.fetchValue(
                "INSERT INTO account (name, kind, scope, is_top_level) VALUES (?, 'checking', 'private', true)"
                        + " RETURNING id",
                name);
    }

    private long category(String name, String kind) {
        String costType = kind.equals("expense") ? "variable" : null;
        return (Long) dsl.fetchValue(
                "INSERT INTO category (name, kind, is_main, cost_type) VALUES (?, ?, true, ?) RETURNING id",
                name,
                kind,
                costType);
    }

    private void close(long accountId, LocalDate closedOn) {
        dsl.execute("UPDATE account SET closed_on = ? WHERE id = ?", closedOn, accountId);
    }

    private int bookingCount() {
        return dsl.fetchCount(dsl.selectFrom("booking"));
    }

    private static Money ct(long cents) {
        return Money.ofCents(cents);
    }

    private static UUID key() {
        return UUID.randomUUID();
    }

    private static void assertRule(Rule rule, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        LedgerRuleViolation.class, e -> assertThat(e.rule()).isEqualTo(rule));
    }
}
