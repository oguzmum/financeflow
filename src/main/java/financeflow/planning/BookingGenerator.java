package financeflow.planning;

import financeflow.ledger.BookingService;
import financeflow.ledger.CaptureSettingChanged;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.planning.domain.Financing;
import financeflow.planning.domain.FinancingRepository;
import financeflow.planning.domain.FinancingSchedule;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.planning.domain.StoredOccurrence;
import financeflow.planning.domain.StoredPayment;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Produces the bookings of all standing orders (ADR-0009 §3). Runs on app start and daily shortly after midnight
 * (Europe/Berlin) and books every due date up to today with {@code dueDate ≥ bookFrom} that has no occurrence row yet,
 * oldest first. A server that was down for three days catches up on the next start; no live job is needed.
 *
 * <p>No booking twice, even with retries or two instances (QA-12):
 *
 * <ul>
 *   <li>One transaction per occurrence: the booking and its occurrence row are written together or not at all.
 *   <li>The order's row is locked first and the occurrence is checked again under the lock, so two runs can't book
 *       the same due date one after the other.
 *   <li>The booking's capture key is derived from (order, due date), and the occurrence row's primary key is
 *       (order, due date): even without the lock, a second booking or a second row can't be stored.
 * </ul>
 *
 * <p>A booking that fails a ledger rule (account closed, category archived, ...) isn't written and no row is stored;
 * the rule's German message is kept on the order ({@code booking_error}) and the next run tries again. The order's
 * later due dates wait, so bookings never appear out of order.
 *
 * <p>Financings (WP-42, ADR-0010 §3) are booked the same way: every computed payment and extra payment due up to
 * today, one transaction each, capture key from (financing, due date, kind), {@code financing_occurrence} as guard.
 *
 * <p>While capture is off (WP-53) nothing is booked: Money Manager delivers these bookings. {@link BookingWindow} moves
 * {@code bookFrom} so that switching it on books from that day on only, and right after the switch the generator runs.
 */
@Service
public class BookingGenerator {

    private static final Logger LOG = LoggerFactory.getLogger(BookingGenerator.class);

    private final StandingOrderRepository repository;
    private final FinancingRepository financings;
    private final BookingService bookings;
    private final PlanningClock clock;
    private final BookingWindow window;
    private final TransactionTemplate transaction;

    BookingGenerator(
            StandingOrderRepository repository,
            FinancingRepository financings,
            BookingService bookings,
            PlanningClock clock,
            BookingWindow window,
            PlatformTransactionManager transactions) {
        this.repository = repository;
        this.financings = financings;
        this.bookings = bookings;
        this.clock = clock;
        this.window = window;
        this.transaction = new TransactionTemplate(transactions);
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        run();
    }

    /** Daily, 00:05 in Germany: far enough past midnight that "today" is the new day on every clock. */
    @Scheduled(cron = "0 5 0 * * *", zone = "Europe/Berlin")
    void daily() {
        run();
    }

    /** Capture was switched on (WP-53): book what is due from today on, after the switch is committed. */
    @TransactionalEventListener
    void onCaptureChanged(CaptureSettingChanged event) {
        if (event.state().enabled()) {
            run();
        }
    }

    /** Books everything due up to today, for every order; nothing while capture is off. */
    public synchronized void run() {
        if (!window.isOpen()) {
            return;
        }
        LocalDate today = clock.today();
        List<StandingOrder> orders = repository.findAll();
        int booked = 0;
        for (StandingOrder order : orders) {
            booked += bookDue(order.id(), today);
        }
        if (booked > 0) {
            LOG.info("standing orders: {} booking(s) created", booked);
        }
        int financed = 0;
        for (Financing financing : financings.findAll()) {
            financed += bookDueFinancing(financing.id(), today);
        }
        if (financed > 0) {
            LOG.info("financings: {} booking(s) created", financed);
        }
    }

    /**
     * Books everything due up to today for one order (after it was created, or a skip was undone).
     *
     * @return how many bookings were created
     */
    public synchronized int bookDue(long standingOrderId) {
        if (!window.isOpen()) {
            return 0;
        }
        return bookDue(standingOrderId, clock.today());
    }

    private int bookDue(long standingOrderId, LocalDate today) {
        int booked = 0;
        while (true) {
            Optional<LocalDate> next;
            try {
                next = transaction.execute(status -> bookNext(standingOrderId, today));
            } catch (LedgerRuleViolation e) {
                LOG.warn("standing order {}: booking failed: {}", standingOrderId, e.getMessage());
                transaction.executeWithoutResult(status -> repository.setBookingError(standingOrderId, e.getMessage()));
                return booked;
            }
            if (next == null || next.isEmpty()) {
                break;
            }
            booked++;
        }
        // Everything due is booked (or nothing was due): an earlier error doesn't apply any more
        transaction.executeWithoutResult(status -> repository.setBookingError(standingOrderId, null));
        return booked;
    }

    /** In one transaction: books the oldest open due date of the order, if there is one. */
    private Optional<LocalDate> bookNext(long standingOrderId, LocalDate today) {
        Optional<StandingOrder> locked = repository.lock(standingOrderId);
        if (locked.isEmpty()) {
            return Optional.empty(); // deleted meanwhile
        }
        StandingOrder order = locked.get();
        Map<LocalDate, StoredOccurrence> stored =
                repository.occurrences(List.of(order.id())).getOrDefault(order.id(), Map.of());
        LocalDate from = order.bookFrom().isAfter(order.anchorDate()) ? order.bookFrom() : order.anchorDate();
        Optional<LocalDate> open = order.schedule().between(from, today).stream()
                .filter(date -> !stored.containsKey(date))
                .findFirst();
        open.ifPresent(dueDate -> book(order, dueDate));
        return open;
    }

    /**
     * Books one occurrence: the ordinary booking through the ledger, then the occurrence row. Must run inside a
     * transaction that holds the order's lock.
     */
    void book(StandingOrder order, LocalDate dueDate) {
        long bookingId = bookings.create(order.bookingFor(dueDate), captureKey(order.id(), dueDate));
        repository.insertOccurrence(new StoredOccurrence(order.id(), dueDate, OccurrenceStatus.BOOKED, bookingId));
    }

    /** The same key for the same (order, due date), on every run and every instance (WP-35 capture key). */
    static UUID captureKey(long standingOrderId, LocalDate dueDate) {
        return UUID.nameUUIDFromBytes(
                ("standing-order:" + standingOrderId + ":" + dueDate).getBytes(StandardCharsets.UTF_8));
    }

    // --- financings (WP-42) ------------------------------------------------------------------------------------------

    /**
     * Books every payment of one financing due up to today (after it was created, or a skip was undone).
     *
     * @return how many bookings were created
     */
    public synchronized int bookDueFinancing(long financingId) {
        if (!window.isOpen()) {
            return 0;
        }
        return bookDueFinancing(financingId, clock.today());
    }

    private int bookDueFinancing(long financingId, LocalDate today) {
        int booked = 0;
        while (true) {
            Boolean next;
            try {
                next = transaction.execute(status -> bookNextFinancing(financingId, today));
            } catch (LedgerRuleViolation e) {
                LOG.warn("financing {}: booking failed: {}", financingId, e.getMessage());
                transaction.executeWithoutResult(status -> financings.setBookingError(financingId, e.getMessage()));
                return booked;
            }
            if (next == null || !next) {
                break;
            }
            booked++;
        }
        transaction.executeWithoutResult(status -> financings.setBookingError(financingId, null));
        return booked;
    }

    /** In one transaction: books the oldest open payment of the financing due up to today, if there is one. */
    private boolean bookNextFinancing(long financingId, LocalDate today) {
        Optional<Financing> locked = financings.lock(financingId);
        if (locked.isEmpty()) {
            return false;
        }
        Financing financing = locked.get();
        Map<StoredPayment.Key, StoredPayment> stored =
                financings.payments(List.of(financingId)).getOrDefault(financingId, Map.of());
        Optional<FinancingSchedule.Row> open = financing.schedule(stored).rows().stream()
                .filter(r -> !r.dueDate().isAfter(today))
                .filter(r -> r.status() == OccurrenceStatus.PLANNED)
                .findFirst();
        open.ifPresent(row -> bookFinancing(financing, row));
        return open.isPresent();
    }

    /** Books one payment: the ordinary booking, then the payment row. Must run inside the financing's lock. */
    void bookFinancing(Financing financing, FinancingSchedule.Row row) {
        long bookingId = bookings.create(
                financing.bookingFor(row), financingCaptureKey(financing.id(), row.dueDate(), row.kind()));
        financings.insertPayment(
                new StoredPayment(financing.id(), row.dueDate(), row.kind(), OccurrenceStatus.BOOKED, bookingId));
    }

    /** The same key for the same (financing, due date, kind), on every run and instance (WP-35 capture key). */
    static UUID financingCaptureKey(long financingId, LocalDate dueDate, financeflow.planning.domain.PaymentKind kind) {
        return UUID.nameUUIDFromBytes(
                ("financing:" + financingId + ":" + dueDate + ":" + kind.name()).getBytes(StandardCharsets.UTF_8));
    }
}
