package financeflow.export;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.jooq.DSLContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Full data export (FR-X-4): accounts, categories and bookings exactly as stored, read in one snapshot so the three
 * lists fit together. Format version 1, described in {@code docs/export/export-format.md}.
 */
@Service
public class DataExport {

    /** Raised when a field is added, renamed or changes meaning. */
    public static final int FORMAT_VERSION = 1;

    public record Snapshot(
            int formatVersion,
            OffsetDateTime exportedAt,
            List<AccountRow> accounts,
            List<CategoryRow> categories,
            List<BookingRow> bookings) {}

    public record AccountRow(
            long id,
            String name,
            String kind,
            String scope,
            Long parentId,
            LocalDate closedOn,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    public record CategoryRow(
            long id,
            String name,
            String kind,
            Long parentId,
            String costType,
            boolean archived,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    /** {@code amount} in cents, always positive; the kind (and for corrections the direction) gives the sign. */
    public record BookingRow(
            long id,
            String kind,
            LocalDate date,
            long amount,
            long accountId,
            Long toAccountId,
            Long categoryId,
            String direction,
            String note,
            String description,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    private final DSLContext dsl;
    private final Clock clock;

    DataExport(DSLContext dsl, ObjectProvider<Clock> clock) {
        this.dsl = dsl;
        this.clock = clock.getIfAvailable(Clock::systemDefaultZone);
    }

    /**
     * Reads everything in one {@code REPEATABLE READ} transaction: a booking saved meanwhile is either fully in the
     * export or not at all. Parents come before their children, so the lists can be inserted in order.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot() {
        List<AccountRow> accounts = dsl.select(
                        ACCOUNT.ID,
                        ACCOUNT.NAME,
                        ACCOUNT.KIND,
                        ACCOUNT.SCOPE,
                        ACCOUNT.PARENT_ID,
                        ACCOUNT.CLOSED_ON,
                        ACCOUNT.CREATED_AT,
                        ACCOUNT.UPDATED_AT)
                .from(ACCOUNT)
                .orderBy(ACCOUNT.PARENT_ID.isNotNull(), ACCOUNT.ID)
                .fetch(r -> new AccountRow(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        r.value4(),
                        r.value5(),
                        r.value6(),
                        r.value7(),
                        r.value8()));

        List<CategoryRow> categories = dsl.select(
                        CATEGORY.ID,
                        CATEGORY.NAME,
                        CATEGORY.KIND,
                        CATEGORY.PARENT_ID,
                        CATEGORY.COST_TYPE,
                        CATEGORY.ARCHIVED,
                        CATEGORY.CREATED_AT,
                        CATEGORY.UPDATED_AT)
                .from(CATEGORY)
                .orderBy(CATEGORY.PARENT_ID.isNotNull(), CATEGORY.ID)
                .fetch(r -> new CategoryRow(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        r.value4(),
                        r.value5(),
                        r.value6(),
                        r.value7(),
                        r.value8()));

        List<BookingRow> bookings = dsl.select(
                        BOOKING.ID,
                        BOOKING.KIND,
                        BOOKING.BOOKING_DATE,
                        BOOKING.AMOUNT,
                        BOOKING.ACCOUNT_ID,
                        BOOKING.TO_ACCOUNT_ID,
                        BOOKING.CATEGORY_ID,
                        BOOKING.DIRECTION,
                        BOOKING.NOTE,
                        BOOKING.DESCRIPTION,
                        BOOKING.CREATED_AT,
                        BOOKING.UPDATED_AT)
                .from(BOOKING)
                .orderBy(BOOKING.BOOKING_DATE, BOOKING.ID)
                .fetch(r -> new BookingRow(
                        r.value1(),
                        r.value2(),
                        r.value3(),
                        r.value4().cents(),
                        r.value5(),
                        r.value6(),
                        r.value7(),
                        r.value8(),
                        r.value9(),
                        r.value10(),
                        r.value11(),
                        r.value12()));

        return new Snapshot(FORMAT_VERSION, OffsetDateTime.now(clock), accounts, categories, bookings);
    }
}
