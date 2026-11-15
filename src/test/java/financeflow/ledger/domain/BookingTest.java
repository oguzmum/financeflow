package financeflow.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.shared.Money;
import java.time.LocalDate;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** Single-row rules of {@link Booking} (er-mvp.md B1-B4, B6), checked before any SQL runs. */
class BookingTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 15);
    private static final Money AMOUNT = Money.ofCents(614);

    @Test
    void factoriesSetOnlyTheFieldsOfTheirKind() {
        assertThat(Booking.expense(DAY, AMOUNT, 1, 7, "Kaffee", null))
                .returns(BookingKind.EXPENSE, Booking::kind)
                .returns(7L, Booking::categoryId)
                .returns(null, Booking::toAccountId)
                .returns(null, Booking::direction);
        assertThat(Booking.transfer(DAY, AMOUNT, 1, 2, null, null))
                .returns(BookingKind.TRANSFER, Booking::kind)
                .returns(2L, Booking::toAccountId)
                .returns(null, Booking::categoryId);
        assertThat(Booking.correction(DAY, AMOUNT, 1, CorrectionDirection.DECREASE, null, null))
                .returns(CorrectionDirection.DECREASE, Booking::direction)
                .returns(null, Booking::categoryId);
    }

    @Test
    void accountIdsContainBothSidesOfATransfer() {
        assertThat(Booking.transfer(DAY, AMOUNT, 1, 2, null, null).accountIds()).containsExactlyInAnyOrder(1L, 2L);
        assertThat(Booking.income(DAY, AMOUNT, 1, 7, null, null).accountIds()).containsExactly(1L);
    }

    @Test
    void blankTextsBecomeNull() {
        Booking booking = Booking.expense(DAY, AMOUNT, 1, 7, "  ", "");
        assertThat(booking.note()).isNull();
        assertThat(booking.description()).isNull();
    }

    @Test
    void textLimits() {
        assertThat(Booking.expense(DAY, AMOUNT, 1, 7, "x".repeat(200), "y".repeat(2000)))
                .isNotNull();
        assertInvalid(() -> Booking.expense(DAY, AMOUNT, 1, 7, "x".repeat(201), null));
        assertInvalid(() -> Booking.expense(DAY, AMOUNT, 1, 7, null, "y".repeat(2001)));
    }

    @Test
    void amountMustBePositive() {
        assertInvalid(() -> Booking.expense(DAY, Money.ZERO, 1, 7, null, null));
        assertInvalid(() -> Booking.expense(DAY, Money.ofCents(-1), 1, 7, null, null));
        assertInvalid(() -> Booking.expense(DAY, null, 1, 7, null, null));
    }

    @Test
    void kindAndDateAreRequired() {
        assertInvalid(() -> new Booking(null, DAY, AMOUNT, 1, null, 7L, null, null, null));
        assertInvalid(() -> Booking.expense(null, AMOUNT, 1, 7, null, null));
    }

    @Test
    void transferNeedsTwoDifferentAccounts() {
        assertInvalid(() -> Booking.transfer(DAY, AMOUNT, 1, 1, null, null));
    }

    @Test
    void fieldsOfOtherKindsAreRejected() {
        // B2: target only on transfers
        assertInvalid(() -> new Booking(BookingKind.EXPENSE, DAY, AMOUNT, 1, 2L, 7L, null, null, null));
        assertInvalid(() -> new Booking(BookingKind.TRANSFER, DAY, AMOUNT, 1, null, null, null, null, null));
        // B3: category only on income/expense
        assertInvalid(() -> new Booking(BookingKind.TRANSFER, DAY, AMOUNT, 1, 2L, 7L, null, null, null));
        assertInvalid(() -> new Booking(BookingKind.INCOME, DAY, AMOUNT, 1, null, null, null, null, null));
        // B4: direction only on corrections
        assertInvalid(() ->
                new Booking(BookingKind.EXPENSE, DAY, AMOUNT, 1, null, 7L, CorrectionDirection.INCREASE, null, null));
        assertInvalid(() -> new Booking(BookingKind.CORRECTION, DAY, AMOUNT, 1, null, null, null, null, null));
    }

    private static void assertInvalid(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        LedgerRuleViolation.class,
                        e -> assertThat(e.rule()).isEqualTo(LedgerRuleViolation.Rule.BOOKING_INVALID));
    }
}
