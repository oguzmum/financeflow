package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.STANDING_ORDER;
import static financeflow.ledger.schema.Tables.STANDING_ORDER_AMOUNT;
import static financeflow.ledger.schema.Tables.STANDING_ORDER_OCCURRENCE;

import financeflow.ledger.schema.tables.records.StandingOrderRecord;
import financeflow.planning.BookingWindow;
import financeflow.planning.domain.AmountVersion;
import financeflow.planning.domain.BookingOrigin;
import financeflow.planning.domain.Interval;
import financeflow.planning.domain.NewStandingOrder;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderKind;
import financeflow.planning.domain.StandingOrderRepository;
import financeflow.planning.domain.StoredOccurrence;
import java.time.LocalDate;
import java.util.AbstractMap;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link StandingOrderRepository}. Enum values are stored as lower-case text (er-mvp.md conventions). */
@Repository
class JooqStandingOrderRepository implements StandingOrderRepository {

    private final DSLContext dsl;
    private final BookingWindow window;

    JooqStandingOrderRepository(DSLContext dsl, BookingWindow window) {
        this.dsl = dsl;
        this.window = window;
    }

    @Override
    public Optional<Long> insert(NewStandingOrder order, LocalDate bookFrom, UUID captureKey) {
        Optional<Long> id = dsl.insertInto(STANDING_ORDER)
                .set(STANDING_ORDER.NAME, order.name())
                .set(STANDING_ORDER.KIND, text(order.kind()))
                .set(STANDING_ORDER.ACCOUNT_ID, order.accountId())
                .set(STANDING_ORDER.TO_ACCOUNT_ID, order.toAccountId())
                .set(STANDING_ORDER.CATEGORY_ID, order.categoryId())
                .set(STANDING_ORDER.INTERVAL, text(order.interval()))
                .set(STANDING_ORDER.ANCHOR_DATE, order.anchorDate())
                .set(STANDING_ORDER.END_DATE, order.endDate())
                .set(STANDING_ORDER.BOOK_FROM, bookFrom)
                .set(STANDING_ORDER.NOTE, order.note())
                .set(STANDING_ORDER.CAPTURE_KEY, captureKey)
                .onConflict(STANDING_ORDER.CAPTURE_KEY)
                .doNothing()
                .returning(STANDING_ORDER.ID)
                .fetchOptional()
                .map(StandingOrderRecord::getId);
        id.ifPresent(orderId -> dsl.insertInto(STANDING_ORDER_AMOUNT)
                .set(STANDING_ORDER_AMOUNT.STANDING_ORDER_ID, orderId)
                .set(STANDING_ORDER_AMOUNT.VALID_FROM, order.anchorDate())
                .set(STANDING_ORDER_AMOUNT.AMOUNT, order.amount())
                .execute());
        return id;
    }

    @Override
    public Optional<StandingOrder> findByCaptureKey(UUID captureKey) {
        return load(STANDING_ORDER.CAPTURE_KEY.eq(captureKey), false).stream().findFirst();
    }

    @Override
    public Optional<StandingOrder> find(long id) {
        return load(STANDING_ORDER.ID.eq(id), false).stream().findFirst();
    }

    @Override
    public Optional<StandingOrder> lock(long id) {
        return load(STANDING_ORDER.ID.eq(id), true).stream().findFirst();
    }

    @Override
    public List<StandingOrder> findAll() {
        return load(DSL.noCondition(), false);
    }

    @Override
    public List<StandingOrder> findByAccount(long accountId) {
        return load(STANDING_ORDER.ACCOUNT_ID.eq(accountId).or(STANDING_ORDER.TO_ACCOUNT_ID.eq(accountId)), false);
    }

    @Override
    public void updateDetails(long id, String name, LocalDate endDate, String note) {
        dsl.update(STANDING_ORDER)
                .set(STANDING_ORDER.NAME, name)
                .set(STANDING_ORDER.END_DATE, endDate)
                .set(STANDING_ORDER.NOTE, note)
                .where(STANDING_ORDER.ID.eq(id))
                .execute();
    }

    @Override
    public void setBookingError(long id, String message) {
        dsl.update(STANDING_ORDER)
                .set(STANDING_ORDER.BOOKING_ERROR, message)
                .where(STANDING_ORDER.ID.eq(id))
                .and(STANDING_ORDER.BOOKING_ERROR.isDistinctFrom(message)) // no needless updated_at change
                .execute();
    }

    @Override
    public void delete(long id) {
        dsl.deleteFrom(STANDING_ORDER).where(STANDING_ORDER.ID.eq(id)).execute();
    }

    @Override
    public int countByCategories(Collection<Long> categoryIds) {
        return dsl.fetchCount(STANDING_ORDER, STANDING_ORDER.CATEGORY_ID.in(categoryIds));
    }

    @Override
    public void repointCategory(long fromId, long toId) {
        dsl.update(STANDING_ORDER)
                .set(STANDING_ORDER.CATEGORY_ID, toId)
                .where(STANDING_ORDER.CATEGORY_ID.eq(fromId))
                .execute();
    }

    @Override
    public void upsertAmount(long id, AmountVersion version, UUID captureKey) {
        dsl.insertInto(STANDING_ORDER_AMOUNT)
                .set(STANDING_ORDER_AMOUNT.STANDING_ORDER_ID, id)
                .set(STANDING_ORDER_AMOUNT.VALID_FROM, version.validFrom())
                .set(STANDING_ORDER_AMOUNT.AMOUNT, version.amount())
                .set(STANDING_ORDER_AMOUNT.CAPTURE_KEY, captureKey)
                .onConflict(STANDING_ORDER_AMOUNT.STANDING_ORDER_ID, STANDING_ORDER_AMOUNT.VALID_FROM)
                .doUpdate()
                .set(STANDING_ORDER_AMOUNT.AMOUNT, version.amount())
                .set(STANDING_ORDER_AMOUNT.CAPTURE_KEY, captureKey)
                .execute();
    }

    @Override
    public Optional<Map.Entry<Long, AmountVersion>> findAmountByCaptureKey(UUID captureKey) {
        return dsl.selectFrom(STANDING_ORDER_AMOUNT)
                .where(STANDING_ORDER_AMOUNT.CAPTURE_KEY.eq(captureKey))
                .fetchOptional(r -> new AbstractMap.SimpleImmutableEntry<>(
                        r.getStandingOrderId(), new AmountVersion(r.getValidFrom(), r.getAmount())));
    }

    @Override
    public Map<Long, Map<LocalDate, StoredOccurrence>> occurrences(Collection<Long> standingOrderIds) {
        Map<Long, Map<LocalDate, StoredOccurrence>> result = new HashMap<>();
        dsl.selectFrom(STANDING_ORDER_OCCURRENCE)
                .where(STANDING_ORDER_OCCURRENCE.STANDING_ORDER_ID.in(standingOrderIds))
                .fetch(r -> new StoredOccurrence(
                        r.getStandingOrderId(),
                        r.getDueDate(),
                        OccurrenceStatus.valueOf(r.getStatus().toUpperCase(Locale.ROOT)),
                        r.getBookingId()))
                .forEach(o -> result.computeIfAbsent(o.standingOrderId(), k -> new TreeMap<>())
                        .put(o.dueDate(), o));
        return result;
    }

    @Override
    public Optional<StoredOccurrence> occurrence(long id, LocalDate dueDate) {
        return Optional.ofNullable(
                occurrences(List.of(id)).getOrDefault(id, Map.of()).get(dueDate));
    }

    @Override
    public void insertOccurrence(StoredOccurrence occurrence) {
        dsl.insertInto(STANDING_ORDER_OCCURRENCE)
                .set(STANDING_ORDER_OCCURRENCE.STANDING_ORDER_ID, occurrence.standingOrderId())
                .set(STANDING_ORDER_OCCURRENCE.DUE_DATE, occurrence.dueDate())
                .set(STANDING_ORDER_OCCURRENCE.STATUS, text(occurrence.status()))
                .set(STANDING_ORDER_OCCURRENCE.BOOKING_ID, occurrence.bookingId())
                .execute();
    }

    @Override
    public void deleteOccurrence(long id, LocalDate dueDate) {
        dsl.deleteFrom(STANDING_ORDER_OCCURRENCE)
                .where(STANDING_ORDER_OCCURRENCE.STANDING_ORDER_ID.eq(id))
                .and(STANDING_ORDER_OCCURRENCE.DUE_DATE.eq(dueDate))
                .execute();
    }

    @Override
    public boolean hasBookings(long id) {
        return dsl.fetchExists(
                STANDING_ORDER_OCCURRENCE,
                STANDING_ORDER_OCCURRENCE
                        .STANDING_ORDER_ID
                        .eq(id)
                        .and(STANDING_ORDER_OCCURRENCE.BOOKING_ID.isNotNull()));
    }

    @Override
    public List<BookingOrigin> origins(Collection<Long> bookingIds) {
        return dsl.select(
                        STANDING_ORDER_OCCURRENCE.BOOKING_ID,
                        STANDING_ORDER.ID,
                        STANDING_ORDER.NAME,
                        STANDING_ORDER_OCCURRENCE.DUE_DATE)
                .from(STANDING_ORDER_OCCURRENCE)
                .join(STANDING_ORDER)
                .on(STANDING_ORDER.ID.eq(STANDING_ORDER_OCCURRENCE.STANDING_ORDER_ID))
                .where(STANDING_ORDER_OCCURRENCE.BOOKING_ID.in(bookingIds))
                .orderBy(STANDING_ORDER_OCCURRENCE.BOOKING_ID)
                .fetch(r -> new BookingOrigin(r.value1(), r.value2(), r.value3(), r.value4()));
    }

    /** Orders matching {@code condition} with their amount versions; two queries, no N+1. */
    private List<StandingOrder> load(Condition condition, boolean forUpdate) {
        var query = dsl.selectFrom(STANDING_ORDER).where(condition).orderBy(STANDING_ORDER.NAME, STANDING_ORDER.ID);
        List<StandingOrderRecord> records = forUpdate ? query.forUpdate().fetch() : query.fetch();
        if (records.isEmpty()) {
            return List.of();
        }
        Map<Long, List<AmountVersion>> amounts = new HashMap<>();
        dsl.selectFrom(STANDING_ORDER_AMOUNT)
                .where(STANDING_ORDER_AMOUNT.STANDING_ORDER_ID.in(
                        records.stream().map(StandingOrderRecord::getId).toList()))
                .forEach(r -> amounts.computeIfAbsent(r.getStandingOrderId(), k -> new java.util.ArrayList<>())
                        .add(new AmountVersion(r.getValidFrom(), r.getAmount())));
        LocalDate floor = window.bookableFrom(); // WP-53: capture toggle
        return records.stream()
                .map(r -> new StandingOrder(
                        r.getId(),
                        r.getName(),
                        StandingOrderKind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                        r.getAccountId(),
                        r.getToAccountId(),
                        r.getCategoryId(),
                        Interval.valueOf(r.getInterval().toUpperCase(Locale.ROOT)),
                        r.getAnchorDate(),
                        r.getEndDate(),
                        r.getBookFrom(),
                        r.getNote(),
                        r.getBookingError(),
                        amounts.getOrDefault(r.getId(), List.of())))
                .map(loaded -> loaded.bookingNotBefore(floor))
                .toList();
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
