package financeflow.planning;

import static financeflow.planning.domain.FinancingRuleViolation.Rule.CAPTURE_KEY_REUSED;
import static financeflow.planning.domain.FinancingRuleViolation.Rule.FINANCING_INVALID;
import static financeflow.planning.domain.FinancingRuleViolation.Rule.FINANCING_IN_USE;
import static financeflow.planning.domain.FinancingRuleViolation.Rule.FINANCING_NOT_FOUND;
import static financeflow.planning.domain.FinancingRuleViolation.Rule.PAYMENT_INVALID;

import financeflow.ledger.BookingService;
import financeflow.ledger.CaptureSettings;
import financeflow.planning.domain.BalanceCheck;
import financeflow.planning.domain.Financing;
import financeflow.planning.domain.FinancingExtraPayment;
import financeflow.planning.domain.FinancingRepository;
import financeflow.planning.domain.FinancingRuleViolation;
import financeflow.planning.domain.FinancingSchedule;
import financeflow.planning.domain.FinancingTerms;
import financeflow.planning.domain.NewFinancing;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.PaymentKind;
import financeflow.planning.domain.StoredPayment;
import java.time.LocalDate;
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
 * Use cases for financings (WP-42, ADR-0010): create (with preview), edit name/note, delete, terms versions, extra
 * payments, balance checks, skip/undo a payment, the schedule, and the payments in a date range (the shared base of the
 * monthly overview and the projection). Every change that affects the schedule is checked by computing it again in the
 * same transaction; a rule violation rolls the change back.
 */
@Service
public class FinancingService {

    private static final DateTimeFormatter GERMAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final FinancingRepository repository;
    private final BookingService bookings;
    private final BookingGenerator generator;
    private final PlanningClock clock;
    private final CaptureSettings capture;
    private final TransactionTemplate transaction;

    FinancingService(
            FinancingRepository repository,
            BookingService bookings,
            BookingGenerator generator,
            PlanningClock clock,
            CaptureSettings capture,
            PlatformTransactionManager transactions) {
        this.capture = capture;
        this.repository = repository;
        this.bookings = bookings;
        this.generator = generator;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactions);
    }

    /** A financing with its computed schedule. */
    public record Planned(Financing financing, FinancingSchedule schedule) {}

    /** One payment of a financing. */
    public record Payment(Financing financing, FinancingSchedule.Row row) {}

    /**
     * The schedule a new financing would have, without saving anything (live preview of the create form).
     *
     * @throws FinancingRuleViolation if the figures don't work out (e.g. the installment doesn't cover the interest)
     */
    public FinancingSchedule preview(NewFinancing financing) {
        return financing.toFinancing(0, clock.today()).schedule(Map.of());
    }

    /**
     * Creates a financing. Idempotent per capture key (QA-12). Checked against the ledger rules with a sample booking
     * and by computing its schedule. {@code bookFrom} is today: payments due today are booked right away, earlier
     * ones never.
     *
     * @return the financing's id
     */
    public long create(NewFinancing input, UUID captureKey) {
        long id = Objects.requireNonNull(transaction.execute(status -> {
            if (captureKey != null) {
                Optional<Long> existing = existingCapture(captureKey, input);
                if (existing.isPresent()) {
                    return existing.get();
                }
            }
            LocalDate today = clock.today();
            Financing financing = input.toFinancing(0, today);
            FinancingSchedule schedule = financing.schedule(Map.of());
            if (!schedule.rows().isEmpty()) {
                bookings.check(financing.bookingFor(schedule.rows().getFirst()));
            }
            return repository
                    .insert(financing, captureKey)
                    .orElseGet(() -> existingCapture(captureKey, input).orElseThrow());
        }));
        generator.bookDueFinancing(id);
        return id;
    }

    @Transactional(readOnly = true)
    public Planned get(long id) {
        Financing financing = load(id);
        return new Planned(financing, financing.schedule(stored(id)));
    }

    /** All financings with their schedules, sorted by name. */
    @Transactional(readOnly = true)
    public List<Planned> list() {
        List<Financing> all = repository.findAll();
        Map<Long, Map<StoredPayment.Key, StoredPayment>> stored =
                repository.payments(all.stream().map(Financing::id).toList());
        List<Planned> result = new ArrayList<>();
        for (Financing financing : all) {
            result.add(new Planned(financing, financing.schedule(stored.getOrDefault(financing.id(), Map.of()))));
        }
        result.sort(Comparator.comparing((Planned p) -> p.financing().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(p -> p.financing().id()));
        return result;
    }

    @Transactional
    public void updateDetails(long id, String name, String note) {
        load(id);
        repository.updateDetails(id, Financing.checkName(name), Financing.checkNote(note));
    }

    /** Deletes a financing whose bookings don't exist (any more). */
    @Transactional
    public void delete(long id) {
        Financing financing = load(id);
        if (repository.hasBookings(id)) {
            throw new FinancingRuleViolation(
                    FINANCING_IN_USE,
                    "„" + financing.name() + "“ hat schon Raten gebucht und lässt sich nicht löschen. Die Buchungen"
                            + " bleiben gültig; eine Abweichung lässt sich mit einem Abgleich der Restschuld"
                            + " korrigieren.");
        }
        repository.delete(id);
    }

    /** Adds or replaces a terms version from a future date on (ADR-0010 §1). */
    @Transactional
    public void addTerms(long id, FinancingTerms terms) {
        Financing financing = lock(id);
        requireFuture(terms.validFrom(), "Neue Konditionen können erst ab morgen gelten.");
        if (financing.isOneOff()) {
            throw invalid("Eine Einmalzahlung hat keine Konditionen.");
        }
        if (!terms.installment().isPositive()) {
            throw invalid("Die Rate muss größer als 0 sein.");
        }
        if (!terms.validFrom().isAfter(financing.firstDueDate())) {
            throw invalid("Neue Konditionen gelten frühestens nach der ersten Rate ("
                    + GERMAN_DATE.format(financing.firstDueDate()) + ").");
        }
        repository.upsertTerms(id, terms);
        recompute(id);
    }

    /** Deletes a future terms version (not the first one). */
    @Transactional
    public void deleteTerms(long id, LocalDate validFrom) {
        Financing financing = lock(id);
        requireFuture(validFrom, "Konditionen, die schon gelten, bleiben. Neue Konditionen ab morgen anlegen.");
        if (financing.terms().stream().noneMatch(t -> t.validFrom().equals(validFrom))) {
            throw invalid("Ab " + GERMAN_DATE.format(validFrom) + " gibt es keine Konditionen.");
        }
        repository.deleteTerms(id, validFrom);
        recompute(id);
    }

    /** Adds or replaces a future extra payment; it must fall before the financing is paid off. */
    @Transactional
    public void addExtraPayment(long id, FinancingExtraPayment payment) {
        requireNotFromPlan(lock(id), payment.dueDate());
        requireFuture(payment.dueDate(), "Eine Sondertilgung lässt sich nur für die Zukunft planen.");
        repository.upsertExtraPayment(id, payment);
        FinancingSchedule schedule = recompute(id);
        boolean applies = schedule.rows().stream()
                .anyMatch(r -> r.kind() == PaymentKind.EXTRA && r.dueDate().equals(payment.dueDate()));
        if (!applies) {
            throw invalid("Am " + GERMAN_DATE.format(payment.dueDate()) + " ist die Finanzierung schon abbezahlt.");
        }
    }

    /**
     * Replaces the future extra payments of the financing's repayment plan (ADR-0015 §3); past ones and those entered
     * by hand stay.
     *
     * @param extras all marked {@code fromPlan} and dated after today
     */
    @Transactional
    public void replacePlannedExtraPayments(long id, List<FinancingExtraPayment> extras) {
        Financing financing = lock(id);
        LocalDate today = clock.today();
        financing.extraPayments().stream()
                .filter(e -> e.fromPlan() && e.dueDate().isAfter(today))
                .forEach(e -> repository.deleteExtraPayment(id, e.dueDate()));
        extras.forEach(e -> repository.upsertExtraPayment(id, e));
        recompute(id);
    }

    /** Removes the plan's future extra payments; the past ones stay as if entered by hand. */
    @Transactional
    public void releasePlannedExtraPayments(long id) {
        replacePlannedExtraPayments(id, List.of());
        repository.keepPlannedExtraPayments(id);
    }

    /** The stored payments (booked, skipped) of a financing, for a what-if schedule. */
    @Transactional(readOnly = true)
    public Map<StoredPayment.Key, StoredPayment> storedPayments(long id) {
        return stored(id);
    }

    @Transactional
    public void deleteExtraPayment(long id, LocalDate dueDate) {
        Financing financing = lock(id);
        requireFuture(dueDate, "Eine fällige oder gebuchte Sondertilgung bleibt; aussetzen statt löschen.");
        if (financing.extraPayments().stream().noneMatch(e -> e.dueDate().equals(dueDate))) {
            throw invalid("Am " + GERMAN_DATE.format(dueDate) + " ist keine Sondertilgung geplant.");
        }
        requireNotFromPlan(financing, dueDate);
        repository.deleteExtraPayment(id, dueDate);
        recompute(id);
    }

    /** Adds or replaces a remaining-debt check from the bank statement (up to today). */
    @Transactional
    public void addBalanceCheck(long id, BalanceCheck check) {
        lock(id);
        if (check.date().isAfter(clock.today())) {
            throw invalid("Ein Abgleich mit der Bank geht nur bis heute.");
        }
        repository.upsertBalanceCheck(id, check);
        recompute(id);
    }

    /**
     * Marks a payment (past or upcoming) as not executed. A booked one loses its booking in the same transaction. It is
     * never booked again; its interest is added to the remaining debt. Repeating it is a no-op.
     */
    @Transactional
    public FinancingSchedule.Row skip(long id, LocalDate dueDate, PaymentKind kind) {
        capture.requireEnabled(); // WP-53 Q19: planning data only while capture is off
        Financing financing = lock(id);
        checkPayment(financing, dueDate, kind);
        Optional<StoredPayment> stored = Optional.ofNullable(stored(id).get(new StoredPayment.Key(dueDate, kind)));
        if (stored.isEmpty()) {
            repository.insertPayment(new StoredPayment(id, dueDate, kind, OccurrenceStatus.SKIPPED, null));
        } else if (stored.get().status() == OccurrenceStatus.BOOKED) {
            bookings.delete(stored.get().bookingId()); // trigger turns the row into "skipped"
        }
        return row(recompute(id), dueDate, kind);
    }

    /** Undoes a skip: a payment due up to today is booked right away, a later one by the generator. */
    @Transactional
    public FinancingSchedule.Row undoSkip(long id, LocalDate dueDate, PaymentKind kind) {
        capture.requireEnabled();
        Financing financing = lock(id);
        checkPayment(financing, dueDate, kind);
        StoredPayment stored = stored(id).get(new StoredPayment.Key(dueDate, kind));
        if (stored != null && stored.status() == OccurrenceStatus.SKIPPED) {
            repository.deletePayment(id, dueDate, kind);
            FinancingSchedule schedule = recompute(id);
            if (!dueDate.isAfter(clock.today())) {
                generator.bookFinancing(financing, row(schedule, dueDate, kind));
            }
        }
        return row(load(id).schedule(stored(id)), dueDate, kind);
    }

    /** Every payment of every financing in {@code [from, to]}, by due date (overview and projection). */
    @Transactional(readOnly = true)
    public List<Payment> payments(LocalDate from, LocalDate to) {
        List<Payment> result = new ArrayList<>();
        for (Planned planned : list()) {
            for (FinancingSchedule.Row row : planned.schedule().between(from, to)) {
                result.add(new Payment(planned.financing(), row));
            }
        }
        result.sort(Comparator.comparing((Payment p) -> p.row().dueDate())
                .thenComparing(p -> p.financing().name(), String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    /** Which financing produced which of these bookings; bookings without one are left out. */
    @Transactional(readOnly = true)
    public List<FinancingRepository.FinancingOrigin> origins(Collection<Long> bookingIds) {
        return bookingIds.isEmpty() ? List.of() : repository.origins(bookingIds);
    }

    // --- rules -------------------------------------------------------------------------------------------------------

    /** Computes the schedule again from what is stored now; throws (and so rolls back) if it doesn't work out. */
    private FinancingSchedule recompute(long id) {
        return load(id).schedule(stored(id));
    }

    private void checkPayment(Financing financing, LocalDate dueDate, PaymentKind kind) {
        FinancingSchedule schedule = financing.schedule(stored(financing.id()));
        boolean exists = schedule.rows().stream()
                .anyMatch(r -> r.kind() == kind && r.dueDate().equals(dueDate));
        if (!exists) {
            throw new FinancingRuleViolation(
                    PAYMENT_INVALID,
                    "Am " + GERMAN_DATE.format(dueDate) + " ist keine "
                            + (kind == PaymentKind.EXTRA ? "Sondertilgung" : "Rate") + " von „" + financing.name()
                            + "“ fällig.");
        }
        if (!financing.isBookable(dueDate)) {
            throw new FinancingRuleViolation(
                    PAYMENT_INVALID,
                    "Die Zahlung am " + GERMAN_DATE.format(dueDate) + " liegt vor dem Buchungsbeginn ("
                            + GERMAN_DATE.format(financing.bookFrom()) + ") und wird ohnehin nicht gebucht.");
        }
    }

    private static FinancingSchedule.Row row(FinancingSchedule schedule, LocalDate dueDate, PaymentKind kind) {
        return schedule.rows().stream()
                .filter(r -> r.kind() == kind && r.dueDate().equals(dueDate))
                .findFirst()
                .orElseThrow(() -> new FinancingRuleViolation(
                        PAYMENT_INVALID, "Am " + GERMAN_DATE.format(dueDate) + " ist keine Zahlung fällig."));
    }

    private static void requireNotFromPlan(Financing financing, LocalDate date) {
        if (financing.extraPayments().stream()
                .anyMatch(e -> e.fromPlan() && e.dueDate().equals(date))) {
            throw invalid("Die Sondertilgung am " + GERMAN_DATE.format(date)
                    + " gehört zum Tilgungsplan. Bitte dort ändern.");
        }
    }

    private void requireFuture(LocalDate date, String message) {
        if (!date.isAfter(clock.today())) {
            throw invalid(message);
        }
    }

    private Optional<Long> existingCapture(UUID captureKey, NewFinancing input) {
        return repository.findByCaptureKey(captureKey).map(existing -> {
            boolean same = existing.name().equals(input.name())
                    && existing.accountId() == input.accountId()
                    && existing.categoryId() == input.categoryId()
                    && existing.principal().equals(input.principal())
                    && existing.firstDueDate().equals(input.firstDueDate())
                    && Objects.equals(existing.lastDueDate(), input.lastDueDate())
                    && existing.terms().getFirst().installment().equals(input.installment())
                    && existing.terms().getFirst().interestRate().compareTo(input.interestRate()) == 0;
            if (!same) {
                throw new FinancingRuleViolation(
                        CAPTURE_KEY_REUSED,
                        "Diese Erfassung wurde schon mit anderem Inhalt gespeichert. Bitte das Formular neu öffnen.");
            }
            return existing.id();
        });
    }

    private Map<StoredPayment.Key, StoredPayment> stored(long id) {
        return repository.payments(List.of(id)).getOrDefault(id, Map.of());
    }

    private Financing load(long id) {
        return repository.find(id).orElseThrow(() -> notFound(id));
    }

    private Financing lock(long id) {
        return repository.lock(id).orElseThrow(() -> notFound(id));
    }

    private static FinancingRuleViolation notFound(long id) {
        return new FinancingRuleViolation(FINANCING_NOT_FOUND, "Die Finanzierung " + id + " gibt es nicht (mehr).");
    }

    private static FinancingRuleViolation invalid(String message) {
        return new FinancingRuleViolation(FINANCING_INVALID, message);
    }
}
