package financeflow.planning.domain;

import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.shared.Money;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Amount versions (temporal property), produced bookings and the single-row rules of a new order. */
class StandingOrderTest {

    private static final StandingOrder RENT = new StandingOrder(
            7,
            "Miete",
            StandingOrderKind.EXPENSE,
            1,
            null,
            10L,
            Interval.MONTHLY,
            parse("2026-01-01"),
            null,
            parse("2026-01-01"),
            "Wohnung Lindenstraße",
            null,
            List.of(
                    new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)),
                    new AmountVersion(parse("2026-01-01"), Money.ofCents(80_000))));

    @Test
    void amountIsTheVersionValidOnTheDate() {
        assertThat(RENT.amounts()).extracting(AmountVersion::validFrom).isSorted();
        assertThat(RENT.amountOn(parse("2025-12-01"))).isEqualTo(Money.ofCents(80_000)); // before the start
        assertThat(RENT.amountOn(parse("2026-01-01"))).isEqualTo(Money.ofCents(80_000));
        assertThat(RENT.amountOn(parse("2026-06-30"))).isEqualTo(Money.ofCents(80_000));
        assertThat(RENT.amountOn(parse("2026-07-01"))).isEqualTo(Money.ofCents(90_000));
        assertThat(RENT.nextAmountChangeAfter(parse("2026-06-01")))
                .contains(new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)));
        assertThat(RENT.nextAmountChangeAfter(parse("2026-07-01"))).isEmpty();
    }

    @Test
    void plannedChangeIsNeitherTheStartNorAfterTheEnd() {
        assertThat(RENT.plannedChangeAfter(parse("2026-06-30")))
                .contains(new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)));
        assertThat(RENT.plannedChangeAfter(parse("2026-07-01"))).isEmpty();
        // Before the start, the first version isn't a change
        assertThat(RENT.plannedChangeAfter(parse("2025-12-01")).map(AmountVersion::validFrom))
                .contains(parse("2026-07-01"));
        StandingOrder endsBefore = new StandingOrder(
                7,
                "Miete",
                StandingOrderKind.EXPENSE,
                1,
                null,
                10L,
                Interval.MONTHLY,
                parse("2026-01-01"),
                parse("2026-06-15"),
                parse("2026-01-01"),
                null,
                null,
                RENT.amounts());
        assertThat(endsBefore.plannedChangeAfter(parse("2026-06-01"))).isEmpty();
    }

    @Test
    void producesAnOrdinaryBookingWithTheAmountOfItsDueDate() {
        Booking june = RENT.bookingFor(parse("2026-06-01"));
        Booking july = RENT.bookingFor(parse("2026-07-01"));

        assertThat(june.kind()).isEqualTo(BookingKind.EXPENSE);
        assertThat(june.date()).isEqualTo(parse("2026-06-01"));
        assertThat(june.amount()).isEqualTo(Money.ofCents(80_000));
        assertThat(june.categoryId()).isEqualTo(10L);
        assertThat(june.note()).isEqualTo("Miete");
        assertThat(june.description()).isEqualTo("Wohnung Lindenstraße");
        assertThat(july.amount()).isEqualTo(Money.ofCents(90_000));
    }

    @Test
    void endedAndBookable() {
        StandingOrder ended = new StandingOrder(
                1,
                "x",
                StandingOrderKind.TRANSFER,
                1,
                2L,
                null,
                Interval.MONTHLY,
                parse("2026-01-15"),
                parse("2026-03-15"),
                parse("2026-02-01"),
                null,
                null,
                List.of(new AmountVersion(parse("2026-01-15"), Money.ofCents(100))));

        assertThat(ended.isEndedOn(parse("2026-03-15"))).isFalse(); // its last day still counts
        assertThat(ended.isEndedOn(parse("2026-03-16"))).isTrue();
        assertThat(ended.isBookable(parse("2026-01-15"))).isFalse(); // before bookFrom
        assertThat(ended.isBookable(parse("2026-02-15"))).isTrue();
        assertThat(ended.bookingFor(parse("2026-02-15")).toAccountId()).isEqualTo(2L);
    }

    @Test
    void newOrderChecksItsFields() {
        assertThat(order("  Miete ", StandingOrderKind.EXPENSE, null, 10L, "   ")
                        .name())
                .isEqualTo("Miete");
        assertThat(order("Miete", StandingOrderKind.EXPENSE, null, 10L, "   ").note())
                .isNull();

        assertInvalid(() -> order(" ", StandingOrderKind.EXPENSE, null, 10L, null), "Der Name fehlt.");
        assertInvalid(() -> order("x".repeat(61), StandingOrderKind.EXPENSE, null, 10L, null), "länger als 60");
        assertInvalid(() -> order("Sparen", StandingOrderKind.TRANSFER, null, null, null), "Zielkonto");
        assertInvalid(() -> order("Sparen", StandingOrderKind.TRANSFER, 1L, null, null), "zwei verschiedene");
        assertInvalid(() -> order("Sparen", StandingOrderKind.TRANSFER, 2L, 10L, null), "Kategorie");
        assertInvalid(() -> order("Miete", StandingOrderKind.EXPENSE, null, null, null), "Kategorie");
        assertInvalid(() -> order("Miete", StandingOrderKind.EXPENSE, null, 10L, "x".repeat(201)), "Notiz");
        assertInvalid(
                () -> new NewStandingOrder(
                        "Miete",
                        StandingOrderKind.EXPENSE,
                        1,
                        null,
                        10L,
                        Interval.MONTHLY,
                        parse("2026-03-01"),
                        parse("2026-02-28"),
                        Money.ofCents(1),
                        null),
                "vor der ersten");
        assertInvalid(
                () -> new NewStandingOrder(
                        "Miete",
                        StandingOrderKind.EXPENSE,
                        1,
                        null,
                        10L,
                        Interval.MONTHLY,
                        parse("2026-03-01"),
                        null,
                        Money.ZERO,
                        null),
                "größer als 0");
    }

    private static NewStandingOrder order(
            String name, StandingOrderKind kind, Long toAccountId, Long categoryId, String note) {
        return new NewStandingOrder(
                name,
                kind,
                1,
                toAccountId,
                categoryId,
                Interval.MONTHLY,
                parse("2026-03-01"),
                null,
                Money.ofCents(100),
                note);
    }

    private static void assertInvalid(Runnable action, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(
                        StandingOrderRuleViolation.class,
                        e -> assertThat(e.rule()).isEqualTo(StandingOrderRuleViolation.Rule.STANDING_ORDER_INVALID))
                .hasMessageContaining(message);
    }
}
