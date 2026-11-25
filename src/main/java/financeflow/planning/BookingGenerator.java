package financeflow.planning;

import financeflow.ledger.BookingService;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.planning.domain.StoredOccurrence;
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
 */
@Service
public class BookingGenerator {

    private static final Logger LOG = LoggerFactory.getLogger(BookingGenerator.class);

    private final StandingOrderRepository repository;
    private final BookingService bookings;
    private final PlanningClock clock;
    private final TransactionTemplate transaction;

    BookingGenerator(
            StandingOrderRepository repository,
            BookingService bookings,
            PlanningClock clock,
            PlatformTransactionManager transactions) {
        this.repository = repository;
        this.bookings = bookings;
        this.clock = clock;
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

    /** Books everything due up to today, for every order. */
    public synchronized void run() {
        LocalDate today = clock.today();
        List<StandingOrder> orders = repository.findAll();
        int booked = 0;
        for (StandingOrder order : orders) {
            booked += bookDue(order.id(), today);
        }
        if (booked > 0) {
            LOG.info("standing orders: {} booking(s) created", booked);
        }
    }

    /**
     * Books everything due up to today for one order (after it was created, or a skip was undone).
     *
     * @return how many bookings were created
     */
    public synchronized int bookDue(long standingOrderId) {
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
}
