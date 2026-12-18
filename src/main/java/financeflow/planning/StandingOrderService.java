package financeflow.planning;

import static financeflow.planning.domain.StandingOrderRuleViolation.Rule.CAPTURE_KEY_REUSED;
import static financeflow.planning.domain.StandingOrderRuleViolation.Rule.OCCURRENCE_INVALID;
import static financeflow.planning.domain.StandingOrderRuleViolation.Rule.STANDING_ORDER_INVALID;
import static financeflow.planning.domain.StandingOrderRuleViolation.Rule.STANDING_ORDER_IN_USE;
import static financeflow.planning.domain.StandingOrderRuleViolation.Rule.STANDING_ORDER_NOT_FOUND;

import financeflow.ledger.AccountService;
import financeflow.ledger.BookingService;
import financeflow.ledger.CaptureSettings;
import financeflow.planning.domain.AmountVersion;
import financeflow.planning.domain.BookingOrigin;
import financeflow.planning.domain.MonthlyOverview;
import financeflow.planning.domain.NewStandingOrder;
import financeflow.planning.domain.Occurrence;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.Schedule;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.planning.domain.StandingOrderRuleViolation;
import financeflow.planning.domain.StoredOccurrence;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Use cases for standing orders (WP-39, ADR-0009): create, edit (name, end date, note, amount), end, delete, amount versions, skip and undo, the
 * monthly overview, occurrences for a date range (the base of the projection) and the origin lookup for bookings.
 */
@Service
public class StandingOrderService {

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final StandingOrderRepository repository;
    private final BookingService bookings;
    private final AccountService accounts;
    private final BookingGenerator generator;
    private final PlanningClock clock;
    private final CaptureSettings capture;
    private final TransactionTemplate transaction;

    StandingOrderService(
            StandingOrderRepository repository,
            BookingService bookings,
            AccountService accounts,
            BookingGenerator generator,
            PlanningClock clock,
            CaptureSettings capture,
            PlatformTransactionManager transactions) {
        this.capture = capture;
        this.repository = repository;
        this.bookings = bookings;
        this.accounts = accounts;
        this.generator = generator;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    /**
     * Creates an order (FR-OV-1, FR-OV-2). Idempotent per capture key (QA-12). Checked against the same ledger rules a
     * booking has (accounts, category, kind, archived, closed account) before it is saved. {@code bookFrom} is today
     * (ADR-0009 §4): due dates before today are never booked, a due date of today is booked right away.
     *
     * @return the order's id
     */
    public long create(NewStandingOrder order, UUID captureKey) {
        long id = Objects.requireNonNull(transaction.execute(status -> {
            if (captureKey != null) {
                Optional<Long> existing = existingCapture(captureKey, order);
                if (existing.isPresent()) {
                    return existing.get();
                }
            }
            LocalDate bookFrom = clock.today();
            checkAgainstLedger(order, bookFrom);
            return repository
                    .insert(order, bookFrom, captureKey)
                    // A parallel request with the same key won the race between the lookup and the insert
                    .orElseGet(() -> existingCapture(captureKey, order).orElseThrow());
        }));
        generator.bookDue(id);
        return id;
    }

    @Transactional(readOnly = true)
    public StandingOrder get(long id) {
        return load(id);
    }

    /**
     * All orders, ended ones included, sorted by name.
     *
     * @param accountId only the orders that book on it (source or transfer target); {@code null} for all
     */
    @Transactional(readOnly = true)
    public List<StandingOrder> list(Long accountId) {
        List<StandingOrder> orders =
                new ArrayList<>(accountId == null ? repository.findAll() : repository.findByAccount(accountId));
        orders.sort(Comparator.comparing(StandingOrder::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(StandingOrder::id));
        return orders;
    }

    /**
     * Replaces the editable fields (ADR-0009 §1 amendment: name, end date, note, amount; everything else means end and
     * create a new one). Bookings already created stay as they are.
     *
     * @param name {@code null} keeps the name
     * @param amount {@code null} keeps the amount; otherwise the amount from the next due date after today on (an
     *     amount version on that date, replacing one there). No change if it is the amount already valid then.
     */
    @Transactional
    public void updateDetails(long id, String name, LocalDate endDate, String note, Money amount) {
        StandingOrder order = load(id);
        String newName = name == null ? order.name() : StandingOrder.checkName(name);
        StandingOrder.checkDetails(order.anchorDate(), endDate, note);
        Optional<AmountVersion> version = Optional.empty();
        if (amount != null) {
            LocalDate next = new Schedule(order.anchorDate(), order.interval(), endDate)
                    .nextAfter(clock.today())
                    .orElseThrow(() -> new StandingOrderRuleViolation(
                            STANDING_ORDER_INVALID,
                            "„" + order.name() + "“ hat keine weitere Ausführung mehr. Ein neuer Betrag gälte nie."));
            if (!order.amountOn(next).equals(amount)) {
                version = Optional.of(new AmountVersion(next, amount));
            }
        }
        repository.updateDetails(id, newName, endDate, StandingOrder.normalizeNote(note));
        version.ifPresent(v -> repository.upsertAmount(id, v, null));
    }

    /** Ends the order on {@code endDate} (inclusive). Bookings already created stay. */
    @Transactional
    public void end(long id, LocalDate endDate) {
        StandingOrder order = load(id);
        if (endDate.isBefore(order.anchorDate())) {
            throw new StandingOrderRuleViolation(
                    STANDING_ORDER_INVALID,
                    "„" + order.name() + "“ beginnt erst am " + GERMAN_DATE.format(order.anchorDate())
                            + ". Ein Dauerauftrag, der noch nicht begonnen hat, lässt sich löschen statt beenden.");
        }
        repository.updateDetails(id, order.name(), endDate, order.note());
    }

    /** Deletes an order whose bookings don't exist (any more). Otherwise it has history: end it instead. */
    @Transactional
    public void delete(long id) {
        StandingOrder order = load(id);
        if (repository.hasBookings(id)) {
            throw new StandingOrderRuleViolation(
                    STANDING_ORDER_IN_USE,
                    "„" + order.name() + "“ hat schon Buchungen erzeugt und lässt sich nicht löschen. Beende ihn"
                            + " stattdessen.");
        }
        repository.delete(id);
    }

    /**
     * Changes the amount from {@code version.validFrom()} on (ADR-0009 §1). A version with the same date is replaced.
     * Bookings already created stay as they are. Idempotent per capture key.
     */
    @Transactional
    public void addAmount(long id, AmountVersion version, UUID captureKey) {
        StandingOrder order = load(id);
        if (captureKey != null) {
            Optional<Map.Entry<Long, AmountVersion>> earlier = repository.findAmountByCaptureKey(captureKey);
            if (earlier.isPresent()) {
                if (earlier.get().getKey() != id || !earlier.get().getValue().equals(version)) {
                    throw keyReused();
                }
                return;
            }
        }
        if (version.validFrom().isBefore(order.anchorDate())) {
            throw new StandingOrderRuleViolation(
                    STANDING_ORDER_INVALID,
                    "Eine Betragsänderung kann frühestens ab der ersten Ausführung ("
                            + GERMAN_DATE.format(order.anchorDate()) + ") gelten.");
        }
        if (order.endDate() != null && version.validFrom().isAfter(order.endDate())) {
            throw new StandingOrderRuleViolation(
                    STANDING_ORDER_INVALID,
                    "„" + order.name() + "“ endet am " + GERMAN_DATE.format(order.endDate())
                            + ". Eine Betragsänderung danach gilt nie.");
        }
        repository.upsertAmount(id, version, captureKey);
    }

    /**
     * Marks an occurrence (past or upcoming) as not executed (ADR-0009 §3). If it was booked, its booking is deleted
     * in the same transaction. It is never booked again. Repeating it is a no-op.
     */
    @Transactional
    public Occurrence skip(long id, LocalDate dueDate) {
        capture.requireEnabled(); // WP-53 Q19: planning data only while capture is off
        StandingOrder order = lock(id);
        checkOccurrence(order, dueDate);
        Optional<StoredOccurrence> stored = repository.occurrence(id, dueDate);
        if (stored.isEmpty()) {
            repository.insertOccurrence(new StoredOccurrence(id, dueDate, OccurrenceStatus.SKIPPED, null));
        } else if (stored.get().status() == OccurrenceStatus.BOOKED) {
            // The FK's ON DELETE SET NULL plus trigger turn the row into "skipped" (V4 migration)
            bookings.delete(stored.get().bookingId());
        }
        return occurrence(id, dueDate);
    }

    /**
     * Undoes a skip (ADR-0009 §3): removes the row, and books a due date up to today right away, in one transaction. A
     * later due date is booked by the generator when it is due. No-op if it isn't skipped.
     *
     * @throws financeflow.ledger.domain.LedgerRuleViolation if the booking breaks a ledger rule; nothing changes then
     */
    @Transactional
    public Occurrence undoSkip(long id, LocalDate dueDate) {
        capture.requireEnabled();
        StandingOrder order = lock(id);
        checkOccurrence(order, dueDate);
        Optional<StoredOccurrence> stored = repository.occurrence(id, dueDate);
        if (stored.isPresent() && stored.get().status() == OccurrenceStatus.SKIPPED) {
            repository.deleteOccurrence(id, dueDate);
            if (!dueDate.isAfter(clock.today())) {
                generator.book(order, dueDate);
            }
        }
        return occurrence(id, dueDate);
    }

    /** The occurrence of the order on a due date, with its current status. */
    @Transactional(readOnly = true)
    public Occurrence occurrence(long id, LocalDate dueDate) {
        StandingOrder order = load(id);
        return Occurrence.of(order, dueDate, stored(order));
    }

    /** The last {@code count} occurrences up to today, newest first. */
    @Transactional(readOnly = true)
    public List<Occurrence> recent(long id, int count) {
        StandingOrder order = load(id);
        Map<LocalDate, StoredOccurrence> stored = stored(order);
        return order.schedule().lastUpTo(clock.today(), count).stream()
                .map(date -> Occurrence.of(order, date, stored))
                .toList();
    }

    /** The next {@code count} occurrences after today, oldest first. */
    @Transactional(readOnly = true)
    public List<Occurrence> upcoming(long id, int count) {
        StandingOrder order = load(id);
        Map<LocalDate, StoredOccurrence> stored = stored(order);
        return order.schedule().nextAfter(clock.today(), count).stream()
                .map(date -> Occurrence.of(order, date, stored))
                .toList();
    }

    /**
     * Every occurrence of every order in {@code [from, to]}, by due date (ADR-0009 §6: the shared base of overview and
     * projection). Skipped ones are included with their status; {@link Occurrence#counts()} tells whether they count.
     */
    @Transactional(readOnly = true)
    public List<Occurrence> occurrences(LocalDate from, LocalDate to) {
        List<StandingOrder> orders = repository.findAll();
        Map<Long, Map<LocalDate, StoredOccurrence>> stored =
                repository.occurrences(orders.stream().map(StandingOrder::id).toList());
        List<Occurrence> result = new ArrayList<>();
        for (StandingOrder order : orders) {
            for (LocalDate date : order.schedule().between(from, to)) {
                result.add(Occurrence.of(order, date, stored.getOrDefault(order.id(), Map.of())));
            }
        }
        result.sort(Comparator.comparing(Occurrence::dueDate).thenComparing(Occurrence::standingOrderId));
        return result;
    }

    /** The monthly overview of an account (ADR-0009 §5), computed now. */
    @Transactional(readOnly = true)
    public MonthlyOverview overview(long accountId, YearMonth month) {
        return overview(accountId, month, List.of());
    }

    /**
     * The monthly overview of an account with the financing payments of that month under "Kosten" (WP-42).
     *
     * @param financingPayments payments of all financings ({@link FinancingService#payments})
     */
    @Transactional(readOnly = true)
    public MonthlyOverview overview(
            long accountId, YearMonth month, List<MonthlyOverview.FinancingItem> financingPayments) {
        List<StandingOrder> orders = repository.findAll();
        return MonthlyOverview.compute(
                accountId,
                month,
                clock.today(),
                orders,
                repository.occurrences(orders.stream().map(StandingOrder::id).toList()),
                financingPayments,
                accounts.annualCostsReserve().orElse(null));
    }

    /** Which standing order produced which of these bookings; bookings without one are left out. */
    @Transactional(readOnly = true)
    public List<BookingOrigin> origins(Collection<Long> bookingIds) {
        return bookingIds.isEmpty() ? List.of() : repository.origins(bookingIds);
    }

    // --- rules -------------------------------------------------------------------------------------------------------

    /**
     * ADR-0009 §1: the same rules as for a captured booking. Checked with a sample booking on the first date that will
     * be booked, so a closed account or an archived category is rejected now and not only at the first due date.
     */
    private void checkAgainstLedger(NewStandingOrder order, LocalDate bookFrom) {
        StandingOrder template = new StandingOrder(
                0,
                order.name(),
                order.kind(),
                order.accountId(),
                order.toAccountId(),
                order.categoryId(),
                order.interval(),
                order.anchorDate(),
                order.endDate(),
                bookFrom,
                order.note(),
                null,
                List.of(new AmountVersion(order.anchorDate(), order.amount())));
        LocalDate firstBooked = bookFrom.isAfter(order.anchorDate()) ? bookFrom : order.anchorDate();
        bookings.check(template.bookingFor(firstBooked));
    }

    private Optional<Long> existingCapture(UUID captureKey, NewStandingOrder order) {
        return repository.findByCaptureKey(captureKey).map(existing -> {
            boolean same = existing.name().equals(order.name())
                    && existing.kind() == order.kind()
                    && existing.accountId() == order.accountId()
                    && Objects.equals(existing.toAccountId(), order.toAccountId())
                    && Objects.equals(existing.categoryId(), order.categoryId())
                    && existing.interval() == order.interval()
                    && existing.anchorDate().equals(order.anchorDate())
                    && existing.amounts().getFirst().amount().equals(order.amount());
            if (!same) {
                throw keyReused();
            }
            return existing.id();
        });
    }

    private static StandingOrderRuleViolation keyReused() {
        return new StandingOrderRuleViolation(
                CAPTURE_KEY_REUSED,
                "Diese Erfassung wurde schon mit anderem Inhalt gespeichert. Bitte das Formular neu öffnen.");
    }

    private static void checkOccurrence(StandingOrder order, LocalDate dueDate) {
        if (!order.schedule().isDueDate(dueDate)) {
            throw new StandingOrderRuleViolation(
                    OCCURRENCE_INVALID,
                    "Am " + GERMAN_DATE.format(dueDate) + " ist keine Ausführung von „" + order.name() + "“ fällig.");
        }
        if (!order.isBookable(dueDate)) {
            throw new StandingOrderRuleViolation(
                    OCCURRENCE_INVALID,
                    "Die Ausführung am " + GERMAN_DATE.format(dueDate) + " liegt vor dem Buchungsbeginn ("
                            + GERMAN_DATE.format(order.bookFrom()) + ") und wird ohnehin nicht gebucht.");
        }
    }

    private Map<LocalDate, StoredOccurrence> stored(StandingOrder order) {
        return repository.occurrences(List.of(order.id())).getOrDefault(order.id(), Map.of());
    }

    private StandingOrder load(long id) {
        return repository.find(id).orElseThrow(() -> notFound(id));
    }

    private StandingOrder lock(long id) {
        return repository.lock(id).orElseThrow(() -> notFound(id));
    }

    private static StandingOrderRuleViolation notFound(long id) {
        return new StandingOrderRuleViolation(
                STANDING_ORDER_NOT_FOUND, "Den Dauerauftrag " + id + " gibt es nicht (mehr).");
    }
}
