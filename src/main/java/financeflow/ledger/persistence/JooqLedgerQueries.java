package financeflow.ledger.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.ACCOUNT_MOVEMENT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.BookingFilter;
import financeflow.ledger.BookingSlice;
import financeflow.ledger.BookingView;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.ledger.schema.tables.Account;
import financeflow.ledger.schema.tables.Category;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.SelectOnConditionStep;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link LedgerQueries}. */
@Repository
class JooqLedgerQueries implements LedgerQueries {

    private static final char LIKE_ESCAPE = '!';

    private static final Account A = ACCOUNT.as("a");
    private static final Account T = ACCOUNT.as("t");
    private static final Category C = CATEGORY.as("c");
    private static final Category M = CATEGORY.as("m");
    private static final Field<String> SUBCATEGORY =
            DSL.when(C.PARENT_ID.isNotNull(), C.NAME).as("subcategory");

    private final DSLContext dsl;

    JooqLedgerQueries(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Map<Long, Money> balances(LocalDate asOf) {
        // SUM over the raw bigint (the Money converter doesn't apply to aggregates)
        Field<Long> cents = DSL.field(ACCOUNT_MOVEMENT.AMOUNT.getQualifiedName(), Long.class);
        Field<BigDecimal> sum = DSL.sum(cents);
        Map<Long, Money> balances = new HashMap<>();
        dsl.select(ACCOUNT_MOVEMENT.ACCOUNT_ID, sum)
                .from(ACCOUNT_MOVEMENT)
                .where(ACCOUNT_MOVEMENT.BOOKING_DATE.le(asOf))
                .groupBy(ACCOUNT_MOVEMENT.ACCOUNT_ID)
                .forEach(r -> balances.put(r.value1(), Money.ofCents(r.value2().longValueExact())));
        return balances;
    }

    @Override
    public Map<Long, NavigableMap<LocalDate, Money>> balanceTimelines(Collection<Long> accountIds, LocalDate upTo) {
        Map<Long, NavigableMap<LocalDate, Money>> timelines = new HashMap<>();
        if (accountIds.isEmpty()) {
            return timelines;
        }
        // Net per account and day, then the running sum per account (raw bigint: no Money converter on aggregates)
        Field<Long> cents = DSL.field(ACCOUNT_MOVEMENT.AMOUNT.getQualifiedName(), Long.class);
        Field<BigDecimal> running = DSL.sum(DSL.sum(cents))
                .over(DSL.partitionBy(ACCOUNT_MOVEMENT.ACCOUNT_ID).orderBy(ACCOUNT_MOVEMENT.BOOKING_DATE));
        dsl.select(ACCOUNT_MOVEMENT.ACCOUNT_ID, ACCOUNT_MOVEMENT.BOOKING_DATE, running)
                .from(ACCOUNT_MOVEMENT)
                .where(ACCOUNT_MOVEMENT.ACCOUNT_ID.in(accountIds))
                .and(ACCOUNT_MOVEMENT.BOOKING_DATE.le(upTo))
                .groupBy(ACCOUNT_MOVEMENT.ACCOUNT_ID, ACCOUNT_MOVEMENT.BOOKING_DATE)
                .forEach(r -> timelines
                        .computeIfAbsent(r.value1(), k -> new TreeMap<>())
                        .put(r.value2(), Money.ofCents(r.value3().longValueExact())));
        return timelines;
    }

    @Override
    public Optional<BookingView> booking(long id) {
        return select().where(BOOKING.ID.eq(id)).fetchOptional(JooqLedgerQueries::toView);
    }

    @Override
    public BookingSlice bookings(BookingFilter filter, BookingSlice.Position after, int limit) {
        List<Condition> where = new ArrayList<>();
        if (filter.from() != null) {
            where.add(BOOKING.BOOKING_DATE.ge(filter.from()));
        }
        if (filter.to() != null) {
            where.add(BOOKING.BOOKING_DATE.le(filter.to()));
        }
        if (filter.accountId() != null) {
            where.add(BOOKING.ACCOUNT_ID.eq(filter.accountId()).or(BOOKING.TO_ACCOUNT_ID.eq(filter.accountId())));
        }
        if (filter.categoryId() != null) {
            where.add(
                    filter.exactCategory()
                            ? C.ID.eq(filter.categoryId())
                            : C.ID.eq(filter.categoryId()).or(C.PARENT_ID.eq(filter.categoryId())));
        }
        if (filter.kind() != null) {
            where.add(BOOKING.KIND.eq(text(filter.kind())));
        }
        if (filter.text() != null && !filter.text().isBlank()) {
            String pattern = "%" + escapeLike(filter.text().strip()) + "%";
            where.add(BOOKING.NOTE
                    .likeIgnoreCase(pattern, LIKE_ESCAPE)
                    .or(BOOKING.DESCRIPTION.likeIgnoreCase(pattern, LIKE_ESCAPE))
                    .or(C.NAME.likeIgnoreCase(pattern, LIKE_ESCAPE))
                    .or(M.NAME.likeIgnoreCase(pattern, LIKE_ESCAPE)));
        }
        if (after != null) {
            where.add(DSL.row(BOOKING.BOOKING_DATE, BOOKING.ID).lt(after.date(), after.id()));
        }
        List<BookingView> rows = select().where(where)
                .orderBy(BOOKING.BOOKING_DATE.desc(), BOOKING.ID.desc())
                .limit(limit + 1)
                .fetch(JooqLedgerQueries::toView);
        if (rows.size() <= limit) {
            return new BookingSlice(rows, null);
        }
        List<BookingView> page = rows.subList(0, limit);
        BookingView last = page.getLast();
        return new BookingSlice(page, new BookingSlice.Position(last.date(), last.id()));
    }

    private SelectOnConditionStep<? extends Record> select() {
        return dsl.select(
                        BOOKING.ID,
                        BOOKING.KIND,
                        BOOKING.BOOKING_DATE,
                        BOOKING.AMOUNT,
                        BOOKING.ACCOUNT_ID,
                        A.NAME,
                        BOOKING.TO_ACCOUNT_ID,
                        T.NAME,
                        BOOKING.CATEGORY_ID,
                        M.NAME,
                        SUBCATEGORY,
                        BOOKING.DIRECTION,
                        BOOKING.NOTE,
                        BOOKING.DESCRIPTION)
                .from(BOOKING)
                .join(A)
                .on(A.ID.eq(BOOKING.ACCOUNT_ID))
                .leftJoin(T)
                .on(T.ID.eq(BOOKING.TO_ACCOUNT_ID))
                .leftJoin(C)
                .on(C.ID.eq(BOOKING.CATEGORY_ID))
                .leftJoin(M)
                .on(M.ID.eq(DSL.coalesce(C.PARENT_ID, C.ID)));
    }

    private static BookingView toView(Record r) {
        String direction = r.get(BOOKING.DIRECTION);
        return new BookingView(
                r.get(BOOKING.ID),
                BookingKind.valueOf(r.get(BOOKING.KIND).toUpperCase(Locale.ROOT)),
                r.get(BOOKING.BOOKING_DATE),
                r.get(BOOKING.AMOUNT),
                r.get(BOOKING.ACCOUNT_ID),
                r.get(A.NAME),
                r.get(BOOKING.TO_ACCOUNT_ID),
                r.get(T.NAME),
                r.get(BOOKING.CATEGORY_ID),
                r.get(M.NAME),
                r.get(SUBCATEGORY),
                direction == null ? null : CorrectionDirection.valueOf(direction.toUpperCase(Locale.ROOT)),
                r.get(BOOKING.NOTE),
                r.get(BOOKING.DESCRIPTION));
    }

    /** The search text is literal: {@code %} and {@code _} match themselves. */
    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
