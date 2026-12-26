package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.FINANCING;
import static financeflow.ledger.schema.Tables.FINANCING_BALANCE_CHECK;
import static financeflow.ledger.schema.Tables.FINANCING_EXTRA_PAYMENT;
import static financeflow.ledger.schema.Tables.FINANCING_OCCURRENCE;
import static financeflow.ledger.schema.Tables.FINANCING_TERMS;

import financeflow.ledger.schema.tables.records.FinancingRecord;
import financeflow.planning.BookingWindow;
import financeflow.planning.domain.BalanceCheck;
import financeflow.planning.domain.Financing;
import financeflow.planning.domain.FinancingExtraPayment;
import financeflow.planning.domain.FinancingRepository;
import financeflow.planning.domain.FinancingTerms;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.PaymentKind;
import financeflow.planning.domain.StoredPayment;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link FinancingRepository}. Amounts are raw bigint cents here, enums lower-case text. */
@Repository
class JooqFinancingRepository implements FinancingRepository {

    private final DSLContext dsl;
    private final BookingWindow window;

    JooqFinancingRepository(DSLContext dsl, BookingWindow window) {
        this.dsl = dsl;
        this.window = window;
    }

    @Override
    public Optional<Long> insert(Financing f, UUID captureKey) {
        Optional<Long> id = dsl.insertInto(FINANCING)
                .set(FINANCING.NAME, f.name())
                .set(FINANCING.ACCOUNT_ID, f.accountId())
                .set(FINANCING.CATEGORY_ID, f.categoryId())
                .set(FINANCING.PRINCIPAL, f.principal().cents())
                .set(FINANCING.FIRST_DUE_DATE, f.firstDueDate())
                .set(FINANCING.LAST_DUE_DATE, f.lastDueDate())
                .set(FINANCING.BOOK_FROM, f.bookFrom())
                .set(FINANCING.NOTE, f.note())
                .set(FINANCING.CAPTURE_KEY, captureKey)
                .onConflict(FINANCING.CAPTURE_KEY)
                .doNothing()
                .returning(FINANCING.ID)
                .fetchOptional()
                .map(FinancingRecord::getId);
        id.ifPresent(financingId -> {
            f.terms().forEach(t -> upsertTerms(financingId, t));
            f.balanceChecks().forEach(c -> upsertBalanceCheck(financingId, c));
            f.extraPayments().forEach(e -> upsertExtraPayment(financingId, e));
        });
        return id;
    }

    @Override
    public Optional<Financing> findByCaptureKey(UUID captureKey) {
        return load(FINANCING.CAPTURE_KEY.eq(captureKey), false).stream().findFirst();
    }

    @Override
    public Optional<Financing> find(long id) {
        return load(FINANCING.ID.eq(id), false).stream().findFirst();
    }

    @Override
    public Optional<Financing> lock(long id) {
        return load(FINANCING.ID.eq(id), true).stream().findFirst();
    }

    @Override
    public List<Financing> findAll() {
        return load(DSL.noCondition(), false);
    }

    @Override
    public void updateDetails(long id, String name, String note) {
        dsl.update(FINANCING)
                .set(FINANCING.NAME, name)
                .set(FINANCING.NOTE, note)
                .where(FINANCING.ID.eq(id))
                .execute();
    }

    @Override
    public void setBookingError(long id, String message) {
        dsl.update(FINANCING)
                .set(FINANCING.BOOKING_ERROR, message)
                .where(FINANCING.ID.eq(id))
                .and(FINANCING.BOOKING_ERROR.isDistinctFrom(message))
                .execute();
    }

    @Override
    public void delete(long id) {
        dsl.deleteFrom(FINANCING).where(FINANCING.ID.eq(id)).execute();
    }

    @Override
    public void upsertTerms(long id, FinancingTerms terms) {
        dsl.insertInto(FINANCING_TERMS)
                .set(FINANCING_TERMS.FINANCING_ID, id)
                .set(FINANCING_TERMS.VALID_FROM, terms.validFrom())
                .set(FINANCING_TERMS.INTEREST_RATE, terms.interestRate())
                .set(FINANCING_TERMS.INSTALLMENT, terms.installment().cents())
                .set(FINANCING_TERMS.ASSUMED, terms.assumed())
                .onConflict(FINANCING_TERMS.FINANCING_ID, FINANCING_TERMS.VALID_FROM)
                .doUpdate()
                .set(FINANCING_TERMS.INTEREST_RATE, terms.interestRate())
                .set(FINANCING_TERMS.INSTALLMENT, terms.installment().cents())
                .set(FINANCING_TERMS.ASSUMED, terms.assumed())
                .execute();
    }

    @Override
    public void deleteTerms(long id, LocalDate validFrom) {
        dsl.deleteFrom(FINANCING_TERMS)
                .where(FINANCING_TERMS.FINANCING_ID.eq(id))
                .and(FINANCING_TERMS.VALID_FROM.eq(validFrom))
                .execute();
    }

    @Override
    public void upsertExtraPayment(long id, FinancingExtraPayment payment) {
        dsl.insertInto(FINANCING_EXTRA_PAYMENT)
                .set(FINANCING_EXTRA_PAYMENT.FINANCING_ID, id)
                .set(FINANCING_EXTRA_PAYMENT.DUE_DATE, payment.dueDate())
                .set(FINANCING_EXTRA_PAYMENT.AMOUNT, payment.amount().cents())
                .set(FINANCING_EXTRA_PAYMENT.FROM_PLAN, payment.fromPlan())
                .onConflict(FINANCING_EXTRA_PAYMENT.FINANCING_ID, FINANCING_EXTRA_PAYMENT.DUE_DATE)
                .doUpdate()
                .set(FINANCING_EXTRA_PAYMENT.AMOUNT, payment.amount().cents())
                .set(FINANCING_EXTRA_PAYMENT.FROM_PLAN, payment.fromPlan())
                .execute();
    }

    @Override
    public void keepPlannedExtraPayments(long id) {
        dsl.update(FINANCING_EXTRA_PAYMENT)
                .set(FINANCING_EXTRA_PAYMENT.FROM_PLAN, false)
                .where(FINANCING_EXTRA_PAYMENT.FINANCING_ID.eq(id))
                .execute();
    }

    @Override
    public void deleteExtraPayment(long id, LocalDate dueDate) {
        dsl.deleteFrom(FINANCING_EXTRA_PAYMENT)
                .where(FINANCING_EXTRA_PAYMENT.FINANCING_ID.eq(id))
                .and(FINANCING_EXTRA_PAYMENT.DUE_DATE.eq(dueDate))
                .execute();
    }

    @Override
    public void upsertBalanceCheck(long id, BalanceCheck check) {
        dsl.insertInto(FINANCING_BALANCE_CHECK)
                .set(FINANCING_BALANCE_CHECK.FINANCING_ID, id)
                .set(FINANCING_BALANCE_CHECK.CHECK_DATE, check.date())
                .set(FINANCING_BALANCE_CHECK.REMAINING, check.remaining().cents())
                .onConflict(FINANCING_BALANCE_CHECK.FINANCING_ID, FINANCING_BALANCE_CHECK.CHECK_DATE)
                .doUpdate()
                .set(FINANCING_BALANCE_CHECK.REMAINING, check.remaining().cents())
                .execute();
    }

    @Override
    public Map<Long, Map<StoredPayment.Key, StoredPayment>> payments(Collection<Long> financingIds) {
        Map<Long, Map<StoredPayment.Key, StoredPayment>> result = new HashMap<>();
        if (financingIds.isEmpty()) {
            return result;
        }
        dsl.selectFrom(FINANCING_OCCURRENCE)
                .where(FINANCING_OCCURRENCE.FINANCING_ID.in(financingIds))
                .fetch(r -> new StoredPayment(
                        r.getFinancingId(),
                        r.getDueDate(),
                        PaymentKind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                        OccurrenceStatus.valueOf(r.getStatus().toUpperCase(Locale.ROOT)),
                        r.getBookingId()))
                .forEach(p -> result.computeIfAbsent(p.financingId(), k -> new HashMap<>())
                        .put(p.key(), p));
        return result;
    }

    @Override
    public void insertPayment(StoredPayment payment) {
        dsl.insertInto(FINANCING_OCCURRENCE)
                .set(FINANCING_OCCURRENCE.FINANCING_ID, payment.financingId())
                .set(FINANCING_OCCURRENCE.DUE_DATE, payment.dueDate())
                .set(FINANCING_OCCURRENCE.KIND, text(payment.kind()))
                .set(FINANCING_OCCURRENCE.STATUS, text(payment.status()))
                .set(FINANCING_OCCURRENCE.BOOKING_ID, payment.bookingId())
                .execute();
    }

    @Override
    public void deletePayment(long id, LocalDate dueDate, PaymentKind kind) {
        dsl.deleteFrom(FINANCING_OCCURRENCE)
                .where(FINANCING_OCCURRENCE.FINANCING_ID.eq(id))
                .and(FINANCING_OCCURRENCE.DUE_DATE.eq(dueDate))
                .and(FINANCING_OCCURRENCE.KIND.eq(text(kind)))
                .execute();
    }

    @Override
    public boolean hasBookings(long id) {
        return dsl.fetchExists(
                FINANCING_OCCURRENCE,
                FINANCING_OCCURRENCE.FINANCING_ID.eq(id).and(FINANCING_OCCURRENCE.BOOKING_ID.isNotNull()));
    }

    @Override
    public List<FinancingOrigin> origins(Collection<Long> bookingIds) {
        if (bookingIds.isEmpty()) {
            return List.of();
        }
        return dsl.select(
                        FINANCING_OCCURRENCE.BOOKING_ID,
                        FINANCING.ID,
                        FINANCING.NAME,
                        FINANCING_OCCURRENCE.DUE_DATE,
                        FINANCING_OCCURRENCE.KIND)
                .from(FINANCING_OCCURRENCE)
                .join(FINANCING)
                .on(FINANCING.ID.eq(FINANCING_OCCURRENCE.FINANCING_ID))
                .where(FINANCING_OCCURRENCE.BOOKING_ID.in(bookingIds))
                .orderBy(FINANCING_OCCURRENCE.BOOKING_ID)
                .fetch(r -> new FinancingOrigin(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        r.value4(),
                        PaymentKind.valueOf(r.value5().toUpperCase(Locale.ROOT))));
    }

    /** Financings matching {@code condition} with terms, extra payments and checks; four queries, no N+1. */
    private List<Financing> load(Condition condition, boolean forUpdate) {
        var query = dsl.selectFrom(FINANCING).where(condition).orderBy(FINANCING.NAME, FINANCING.ID);
        List<FinancingRecord> records = forUpdate ? query.forUpdate().fetch() : query.fetch();
        if (records.isEmpty()) {
            return List.of();
        }
        List<Long> ids = records.stream().map(FinancingRecord::getId).toList();
        Map<Long, List<FinancingTerms>> terms = new HashMap<>();
        dsl.selectFrom(FINANCING_TERMS)
                .where(FINANCING_TERMS.FINANCING_ID.in(ids))
                .forEach(r -> terms.computeIfAbsent(r.getFinancingId(), k -> new ArrayList<>())
                        .add(new FinancingTerms(
                                r.getValidFrom(),
                                r.getInterestRate(),
                                Money.ofCents(r.getInstallment()),
                                r.getAssumed())));
        Map<Long, List<FinancingExtraPayment>> extras = new HashMap<>();
        dsl.selectFrom(FINANCING_EXTRA_PAYMENT)
                .where(FINANCING_EXTRA_PAYMENT.FINANCING_ID.in(ids))
                .forEach(r -> extras.computeIfAbsent(r.getFinancingId(), k -> new ArrayList<>())
                        .add(new FinancingExtraPayment(r.getDueDate(), Money.ofCents(r.getAmount()), r.getFromPlan())));
        Map<Long, List<BalanceCheck>> checks = new HashMap<>();
        dsl.selectFrom(FINANCING_BALANCE_CHECK)
                .where(FINANCING_BALANCE_CHECK.FINANCING_ID.in(ids))
                .forEach(r -> checks.computeIfAbsent(r.getFinancingId(), k -> new ArrayList<>())
                        .add(new BalanceCheck(r.getCheckDate(), Money.ofCents(r.getRemaining()))));
        LocalDate floor = window.bookableFrom(); // WP-53: capture toggle
        return records.stream()
                .map(r -> new Financing(
                        r.getId(),
                        r.getName(),
                        r.getAccountId(),
                        r.getCategoryId(),
                        Money.ofCents(r.getPrincipal()),
                        r.getFirstDueDate(),
                        r.getLastDueDate(),
                        r.getBookFrom(),
                        r.getNote(),
                        r.getBookingError(),
                        terms.getOrDefault(r.getId(), List.of()),
                        extras.getOrDefault(r.getId(), List.of()),
                        checks.getOrDefault(r.getId(), List.of())))
                .map(loaded -> loaded.bookingNotBefore(floor))
                .toList();
    }

    @Override
    public int countByCategories(Collection<Long> categoryIds) {
        return dsl.fetchCount(FINANCING, FINANCING.CATEGORY_ID.in(categoryIds));
    }

    @Override
    public void repointCategory(long fromId, long toId) {
        dsl.update(FINANCING)
                .set(FINANCING.CATEGORY_ID, toId)
                .where(FINANCING.CATEGORY_ID.eq(fromId))
                .execute();
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
