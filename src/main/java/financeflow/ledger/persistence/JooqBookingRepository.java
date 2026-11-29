package financeflow.ledger.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.ACCOUNT_MOVEMENT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.BookingRepository;
import financeflow.ledger.domain.BookingStats;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.CategoryRef;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.ledger.domain.StoredBooking;
import financeflow.ledger.schema.tables.records.BookingRecord;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link BookingRepository}. Enum values are stored as lower-case text (er-mvp.md conventions). */
@Repository
class JooqBookingRepository implements BookingRepository {

    private final DSLContext dsl;

    JooqBookingRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<StoredBooking> find(long id) {
        return dsl.selectFrom(BOOKING).where(BOOKING.ID.eq(id)).fetchOptional().map(JooqBookingRepository::toStored);
    }

    @Override
    public Optional<StoredBooking> findByCaptureKey(UUID captureKey) {
        return dsl.selectFrom(BOOKING)
                .where(BOOKING.CAPTURE_KEY.eq(captureKey))
                .fetchOptional()
                .map(JooqBookingRepository::toStored);
    }

    @Override
    public Optional<Long> insert(Booking booking, UUID captureKey) {
        BookingRecord record = toRecord(booking);
        record.setCaptureKey(captureKey);
        return dsl.insertInto(BOOKING)
                .set(record)
                .onConflict(BOOKING.CAPTURE_KEY)
                .doNothing()
                .returning(BOOKING.ID)
                .fetchOptional()
                .map(BookingRecord::getId);
    }

    @Override
    public void update(long id, Booking booking) {
        BookingRecord record = toRecord(booking);
        // Only the content columns; capture_key and the timestamps stay as they are
        dsl.update(BOOKING).set(record).where(BOOKING.ID.eq(id)).execute();
    }

    @Override
    public void delete(long id) {
        dsl.deleteFrom(BOOKING).where(BOOKING.ID.eq(id)).execute();
    }

    @Override
    public Optional<AccountRef> findAccount(long id) {
        return dsl.select(ACCOUNT.ID, ACCOUNT.NAME, ACCOUNT.CLOSED_ON)
                .from(ACCOUNT)
                .where(ACCOUNT.ID.eq(id))
                .fetchOptional(r -> new AccountRef(r.value1(), r.value2(), r.value3()));
    }

    @Override
    public Optional<CategoryRef> findCategory(long id) {
        // Effective archived flag: a subcategory of an archived main category counts as archived (ADR-0004 rule 9)
        var parent = CATEGORY.as("parent");
        return dsl.select(
                        CATEGORY.ID,
                        CATEGORY.NAME,
                        CATEGORY.KIND,
                        DSL.field(CATEGORY.ARCHIVED
                                .isTrue()
                                .or(DSL.coalesce(parent.ARCHIVED, DSL.inline(false))
                                        .isTrue())))
                .from(CATEGORY)
                .leftJoin(parent)
                .on(parent.ID.eq(CATEGORY.PARENT_ID))
                .where(CATEGORY.ID.eq(id))
                .fetchOptional(r -> new CategoryRef(
                        r.value1(), r.value2(), CategoryKind.valueOf(r.value3().toUpperCase(Locale.ROOT)), r.value4()));
    }

    @Override
    public Money balance(long accountId, LocalDate asOf) {
        return sumMovements(ACCOUNT_MOVEMENT.ACCOUNT_ID.eq(accountId).and(ACCOUNT_MOVEMENT.BOOKING_DATE.le(asOf)));
    }

    @Override
    public Money balance(long accountId) {
        return sumMovements(ACCOUNT_MOVEMENT.ACCOUNT_ID.eq(accountId));
    }

    @Override
    public BookingStats statsByCategories(Collection<Long> categoryIds) {
        return stats(BOOKING.CATEGORY_ID.in(categoryIds));
    }

    @Override
    public BookingStats statsByIds(Collection<Long> bookingIds) {
        return stats(BOOKING.ID.in(bookingIds));
    }

    private BookingStats stats(Condition condition) {
        // SUM over the raw bigint column, as in sumMovements
        Field<Long> cents = DSL.field(BOOKING.AMOUNT.getQualifiedName(), Long.class);
        var r = dsl.select(
                        DSL.count(),
                        DSL.coalesce(DSL.sum(cents), BigDecimal.ZERO),
                        DSL.min(BOOKING.BOOKING_DATE),
                        DSL.max(BOOKING.BOOKING_DATE))
                .from(BOOKING)
                .where(condition)
                .fetchSingle();
        return new BookingStats(r.value1(), Money.ofCents(r.value2().longValueExact()), r.value3(), r.value4());
    }

    @Override
    public Map<Long, Long> categoriesOf(Collection<Long> bookingIds) {
        Map<Long, Long> categories = new HashMap<>();
        dsl.select(BOOKING.ID, BOOKING.CATEGORY_ID)
                .from(BOOKING)
                .where(BOOKING.ID.in(bookingIds))
                .forEach(r -> categories.put(r.value1(), r.value2() == null ? 0L : r.value2()));
        return categories;
    }

    @Override
    public int repointCategory(long fromCategoryId, long toCategoryId) {
        return dsl.update(BOOKING)
                .set(BOOKING.CATEGORY_ID, toCategoryId)
                .where(BOOKING.CATEGORY_ID.eq(fromCategoryId))
                .execute();
    }

    @Override
    public int reassignCategory(Collection<Long> bookingIds, long fromCategoryId, long toCategoryId) {
        return dsl.update(BOOKING)
                .set(BOOKING.CATEGORY_ID, toCategoryId)
                .where(BOOKING.ID.in(bookingIds))
                .and(BOOKING.CATEGORY_ID.eq(fromCategoryId))
                .execute();
    }

    private Money sumMovements(Condition condition) {
        // SUM over the raw bigint column (the Money converter doesn't apply to aggregates). PostgreSQL returns numeric;
        // longValueExact fails loudly instead of truncating if a balance ever left the long range.
        Field<Long> cents = DSL.field(ACCOUNT_MOVEMENT.AMOUNT.getQualifiedName(), Long.class);
        BigDecimal sum = dsl.select(DSL.coalesce(DSL.sum(cents), BigDecimal.ZERO))
                .from(ACCOUNT_MOVEMENT)
                .where(condition)
                .fetchSingle()
                .value1();
        return Money.ofCents(sum.longValueExact());
    }

    private BookingRecord toRecord(Booking booking) {
        BookingRecord record = dsl.newRecord(BOOKING);
        record.setKind(text(booking.kind()));
        record.setBookingDate(booking.date());
        record.setAmount(booking.amount());
        record.setAccountId(booking.accountId());
        record.setToAccountId(booking.toAccountId());
        record.setCategoryId(booking.categoryId());
        record.setDirection(booking.direction() == null ? null : text(booking.direction()));
        record.setNote(booking.note());
        record.setDescription(booking.description());
        return record;
    }

    private static StoredBooking toStored(BookingRecord r) {
        Booking booking = new Booking(
                BookingKind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                r.getBookingDate(),
                r.getAmount(),
                r.getAccountId(),
                r.getToAccountId(),
                r.getCategoryId(),
                r.getDirection() == null
                        ? null
                        : CorrectionDirection.valueOf(r.getDirection().toUpperCase(Locale.ROOT)),
                r.getNote(),
                r.getDescription());
        return new StoredBooking(r.getId(), booking);
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
