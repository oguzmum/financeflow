package financeflow.planning;

import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.STANDING_ORDER_OCCURRENCE;
import static java.time.LocalDate.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import financeflow.ApiTestSupport;
import financeflow.PostgresTestConfiguration;
import financeflow.ledger.BookingService;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.planning.domain.AmountVersion;
import financeflow.planning.domain.Interval;
import financeflow.planning.domain.NewStandingOrder;
import financeflow.planning.domain.Occurrence;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.StandingOrderKind;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.planning.domain.StandingOrderRuleViolation;
import financeflow.planning.domain.StoredOccurrence;
import financeflow.shared.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The generator and the occurrence use cases against a real database (ADR-0009 §3): catch-up after downtime, no
 * double bookings (retries, two instances), skip and undo, deleted bookings, booking errors, amount versions.
 */
@Import({PostgresTestConfiguration.class, TestClock.Config.class})
class BookingGeneratorIT extends ApiTestSupport {

    @Autowired
    private TestClock clock;

    @Autowired
    private StandingOrderService orders;

    @Autowired
    private BookingGenerator generator;

    @Autowired
    private StandingOrderRepository repository;

    @Autowired
    private financeflow.planning.domain.FinancingRepository financingRepository;

    @Autowired
    private BookingService bookings;

    @Autowired
    private PlanningClock planningClock;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private BookingWindow window;

    private long giro;
    private long tagesgeld;
    private long wohnen;
    private long gehalt;

    @BeforeEach
    void seed() throws Exception {
        clock.setToday(parse("2026-04-20"));
        giro = account("Girokonto", "checking", "private");
        tagesgeld = account("Tagesgeld", "savings", "private");
        wohnen = expenseCategory("Wohnen", "fixed");
        gehalt = incomeCategory("Gehalt");
    }

    @Test
    void catchesUpEverythingDueAfterDowntimeAndNothingTwice() {
        long rent = rent("2026-05-01");
        assertThat(bookingDates()).isEmpty();

        clock.setToday(parse("2026-07-03")); // the server was down since April
        generator.run();
        generator.run();

        assertThat(bookingDates()).containsExactly(parse("2026-05-01"), parse("2026-06-01"), parse("2026-07-01"));
        assertThat(statuses(rent)).containsOnly(OccurrenceStatus.BOOKED);
        assertThat(bookings.balance(giro, parse("2026-07-31"))).isEqualTo(Money.ofCents(-3 * 80_000));
    }

    @Test
    void dueDateOfTodayIsBookedOnCreateAndPastOnesNever() {
        clock.setToday(parse("2026-05-01"));
        rentFrom("2026-01-01"); // Jan-Apr already exist in the ledger (migration or captured by hand)

        assertThat(bookingDates()).containsExactly(parse("2026-05-01"));
        assertThat(orders.recent(repository.findAll().getFirst().id(), 6))
                .extracting(Occurrence::status)
                .containsExactly(
                        OccurrenceStatus.BOOKED,
                        OccurrenceStatus.NOT_BOOKED,
                        OccurrenceStatus.NOT_BOOKED,
                        OccurrenceStatus.NOT_BOOKED,
                        OccurrenceStatus.NOT_BOOKED);
    }

    @Test
    void todayIsTheDateInGermany() {
        rent("2026-06-01");

        clock.setInstant(Instant.parse("2026-05-31T22:30:00Z")); // 00:30 on 01.06. in Berlin, still 31.05. in UTC
        assertThat(planningClock.today()).isEqualTo(parse("2026-06-01"));
        generator.run();

        assertThat(bookingDates()).containsExactly(parse("2026-06-01"));
    }

    @Test
    void amountVersionAppliesFromItsDateAndBookedOnesStay() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-06-15"));
        generator.run();

        orders.addAmount(rent, new AmountVersion(parse("2026-07-01"), Money.ofCents(90_000)), UUID.randomUUID());
        orders.addAmount(rent, new AmountVersion(parse("2026-06-01"), Money.ofCents(85_000)), UUID.randomUUID());
        clock.setToday(parse("2026-07-01"));
        generator.run();

        assertThat(dsl.select(BOOKING.AMOUNT)
                        .from(BOOKING)
                        .orderBy(BOOKING.BOOKING_DATE)
                        .fetch(r -> r.value1()))
                .containsExactly(Money.ofCents(80_000), Money.ofCents(80_000), Money.ofCents(90_000));
    }

    @Test
    void skippingABookedOccurrenceDeletesItsBookingForGood() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-06-10"));
        generator.run();

        Occurrence skipped = orders.skip(rent, parse("2026-05-01"));
        orders.skip(rent, parse("2026-05-01")); // no-op
        generator.run();

        assertThat(skipped.status()).isEqualTo(OccurrenceStatus.SKIPPED);
        assertThat(bookingDates()).containsExactly(parse("2026-06-01"));
    }

    @Test
    void undoBooksAPastOccurrenceRightAway() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-10"));
        generator.run();
        orders.skip(rent, parse("2026-05-01"));

        Occurrence undone = orders.undoSkip(rent, parse("2026-05-01"));

        assertThat(undone.status()).isEqualTo(OccurrenceStatus.BOOKED);
        assertThat(bookingDates()).containsExactly(parse("2026-05-01"));
    }

    @Test
    void skippedUpcomingOccurrenceIsNeverBookedAndUndoLeavesItToTheGenerator() {
        long rent = rent("2026-05-01");
        orders.skip(rent, parse("2026-06-01"));
        orders.skip(rent, parse("2026-07-01"));

        clock.setToday(parse("2026-06-20"));
        generator.run();
        assertThat(bookingDates()).containsExactly(parse("2026-05-01"));

        Occurrence july = orders.undoSkip(rent, parse("2026-07-01"));
        assertThat(july.status()).isEqualTo(OccurrenceStatus.PLANNED);
        assertThat(bookingDates()).containsExactly(parse("2026-05-01")); // not booked before it's due

        clock.setToday(parse("2026-07-01"));
        generator.run();
        assertThat(bookingDates()).containsExactly(parse("2026-05-01"), parse("2026-07-01"));
    }

    @Test
    void deletingAProducedBookingCountsAsSkipped() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-01"));
        generator.run();
        long bookingId = dsl.select(BOOKING.ID).from(BOOKING).fetchSingle().value1();

        bookings.delete(bookingId); // in the transaction list, the ledger knows nothing about planning
        generator.run();

        assertThat(bookingDates()).isEmpty();
        assertThat(orders.occurrence(rent, parse("2026-05-01")).status()).isEqualTo(OccurrenceStatus.SKIPPED);
    }

    @Test
    void producedBookingIsOrdinaryAndKnowsItsOrigin() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-01"));
        generator.run();
        long bookingId = dsl.select(BOOKING.ID).from(BOOKING).fetchSingle().value1();

        bookings.edit(bookingId, Booking.expense(parse("2026-05-02"), Money.ofCents(81_000), giro, wohnen, "x", null));
        clock.setToday(parse("2026-05-05"));
        generator.run();

        assertThat(orders.origins(List.of(bookingId, 999L))).singleElement().satisfies(o -> {
            assertThat(o.standingOrderId()).isEqualTo(rent);
            assertThat(o.standingOrderName()).isEqualTo("Miete");
            assertThat(o.dueDate()).isEqualTo(parse("2026-05-01"));
        });
        assertThat(bookingDates()).containsExactly(parse("2026-05-02")); // the edit stays, no second booking
    }

    @Test
    void bookingErrorIsKeptOnTheOrderAndRetriedOnTheNextRun() throws Exception {
        long rent = rent("2026-05-01");
        patch("/api/categories/" + wohnen, """
                {"archived": true}""").andExpect(status().isOk());

        clock.setToday(parse("2026-06-02"));
        generator.run();

        assertThat(bookingDates()).isEmpty();
        assertThat(dsl.fetchCount(STANDING_ORDER_OCCURRENCE)).isZero();
        assertThat(orders.get(rent).bookingError()).contains("archiviert");

        patch("/api/categories/" + wohnen, """
                {"archived": false}""").andExpect(status().isOk());
        generator.run();

        assertThat(bookingDates()).containsExactly(parse("2026-05-01"), parse("2026-06-01"));
        assertThat(orders.get(rent).bookingError()).isNull();
    }

    @Test
    void twoInstancesRunningAtOnceBookEachDueDateOnce() throws Exception {
        rent("2026-05-01");
        orders.create(
                new NewStandingOrder(
                        "Gehalt",
                        StandingOrderKind.INCOME,
                        giro,
                        null,
                        gehalt,
                        Interval.MONTHLY,
                        parse("2026-04-28"),
                        null,
                        Money.ofCents(300_000),
                        null),
                UUID.randomUUID());
        clock.setToday(parse("2027-04-30"));

        // A second app instance: its own generator, same database
        BookingGenerator other =
                new BookingGenerator(repository, financingRepository, bookings, planningClock, window, transactions);
        List<Callable<Integer>> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            BookingGenerator g = i % 2 == 0 ? generator : other;
            runs.add(() -> {
                g.run();
                return 0;
            });
        }
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            for (Future<Integer> f : pool.invokeAll(runs)) {
                f.get();
            }
        }

        // Rent: 01.05.2026 - 01.04.2027; salary: 28.04.2026 - 28.04.2027
        assertThat(dsl.fetchCount(BOOKING)).isEqualTo(12 + 13);
        assertThat(dsl.fetchCount(STANDING_ORDER_OCCURRENCE)).isEqualTo(25);
    }

    @Test
    void databaseRejectsASecondRowForTheSameDueDate() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-01"));
        generator.run();
        TransactionTemplate tx = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.insertOccurrence(
                        new StoredOccurrence(rent, parse("2026-05-01"), OccurrenceStatus.SKIPPED, null))))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A retry of the booking itself returns the existing one (capture key derived from order and due date)
        long again = bookings.create(
                repository.find(rent).orElseThrow().bookingFor(parse("2026-05-01")),
                BookingGenerator.captureKey(rent, parse("2026-05-01")));
        assertThat(again)
                .isEqualTo(dsl.select(BOOKING.ID).from(BOOKING).fetchSingle().value1());
    }

    @Test
    void skipChecksTheDate() {
        long rent = rent("2026-05-01");

        assertThatThrownBy(() -> orders.skip(rent, parse("2026-05-02")))
                .isInstanceOfSatisfying(
                        StandingOrderRuleViolation.class,
                        e -> assertThat(e.rule()).isEqualTo(StandingOrderRuleViolation.Rule.OCCURRENCE_INVALID));
        long old = rentFrom("2026-01-01"); // bookFrom = 20.04.
        assertThatThrownBy(() -> orders.skip(old, parse("2026-02-01"))).hasMessageContaining("Buchungsbeginn");
    }

    @Test
    void undoFailingALedgerRuleChangesNothing() throws Exception {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-01"));
        generator.run();
        orders.skip(rent, parse("2026-05-01"));
        patch("/api/categories/" + wohnen, """
                {"archived": true}""").andExpect(status().isOk());

        assertThatThrownBy(() -> orders.undoSkip(rent, parse("2026-05-01"))).isInstanceOf(LedgerRuleViolation.class);
        assertThat(orders.occurrence(rent, parse("2026-05-01")).status()).isEqualTo(OccurrenceStatus.SKIPPED);
    }

    @Test
    void deleteOnlyWithoutBookings() {
        long rent = rent("2026-05-01");
        clock.setToday(parse("2026-05-01"));
        generator.run();

        assertThatThrownBy(() -> orders.delete(rent))
                .isInstanceOfSatisfying(
                        StandingOrderRuleViolation.class,
                        e -> assertThat(e.rule()).isEqualTo(StandingOrderRuleViolation.Rule.STANDING_ORDER_IN_USE));

        orders.skip(rent, parse("2026-05-01"));
        orders.delete(rent);
        assertThat(repository.find(rent)).isEmpty();
    }

    @Test
    void occurrencesForADateRangeAcrossOrders() {
        long rent = rent("2026-05-01");
        long saving = orders.create(
                new NewStandingOrder(
                        "Sparen",
                        StandingOrderKind.TRANSFER,
                        giro,
                        tagesgeld,
                        null,
                        Interval.QUARTERLY,
                        parse("2026-05-15"),
                        null,
                        Money.ofCents(20_000),
                        null),
                UUID.randomUUID());
        orders.skip(rent, parse("2026-06-01"));

        List<Occurrence> range = orders.occurrences(parse("2026-05-01"), parse("2026-08-31"));

        assertThat(range)
                .extracting(Occurrence::standingOrderId, Occurrence::dueDate, Occurrence::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(rent, parse("2026-05-01"), OccurrenceStatus.PLANNED),
                        org.assertj.core.groups.Tuple.tuple(saving, parse("2026-05-15"), OccurrenceStatus.PLANNED),
                        org.assertj.core.groups.Tuple.tuple(rent, parse("2026-06-01"), OccurrenceStatus.SKIPPED),
                        org.assertj.core.groups.Tuple.tuple(rent, parse("2026-07-01"), OccurrenceStatus.PLANNED),
                        org.assertj.core.groups.Tuple.tuple(rent, parse("2026-08-01"), OccurrenceStatus.PLANNED),
                        org.assertj.core.groups.Tuple.tuple(saving, parse("2026-08-15"), OccurrenceStatus.PLANNED));
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private long rent(String anchor) {
        return rentFrom(anchor);
    }

    private long rentFrom(String anchor) {
        return orders.create(
                new NewStandingOrder(
                        "Miete",
                        StandingOrderKind.EXPENSE,
                        giro,
                        null,
                        wohnen,
                        Interval.MONTHLY,
                        parse(anchor),
                        null,
                        Money.ofCents(80_000),
                        null),
                UUID.randomUUID());
    }

    private List<LocalDate> bookingDates() {
        return dsl.select(BOOKING.BOOKING_DATE)
                .from(BOOKING)
                .orderBy(BOOKING.BOOKING_DATE)
                .fetch(r -> r.value1());
    }

    private List<OccurrenceStatus> statuses(long id) {
        return orders.recent(id, 12).stream().map(Occurrence::status).toList();
    }
}
