package financeflow.export;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;
import static financeflow.ledger.schema.Tables.WISHLIST_SETTINGS;
import static financeflow.ledger.schema.Tables.WISH_ITEM;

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
 * Full data export (FR-X-4): accounts, categories, bookings, wishes and the wishlist settings exactly as stored, read in
 * one snapshot so the lists fit together. Format version 2 (version 1 had no wishlist), described in
 * {@code docs/export/export-format.md}.
 */
@Service
public class DataExport {

    /** Raised when a field is added, renamed or changes meaning. */
    public static final int FORMAT_VERSION = 2;

    public record Snapshot(
            int formatVersion,
            OffsetDateTime exportedAt,
            List<AccountRow> accounts,
            List<CategoryRow> categories,
            List<BookingRow> bookings,
            List<WishItemRow> wishItems,
            WishlistSettingsRow wishlistSettings) {}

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

    /** A wish of any status (WP-48); amounts in cents. */
    public record WishItemRow(
            long id,
            String name,
            long price,
            Long expectedPrice,
            LocalDate addedOn,
            String reason,
            String priority,
            String url,
            String note,
            boolean excludeFromExpenses,
            String status,
            LocalDate closedOn,
            Long paidPrice,
            String dropReason,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    /** The one settings row of the wishlist (WP-48). */
    public record WishlistSettingsRow(int noticeDays, int longDays, Long plannedCategoryId, OffsetDateTime updatedAt) {}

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

        List<WishItemRow> wishItems = dsl.selectFrom(WISH_ITEM)
                .orderBy(WISH_ITEM.ID)
                .fetch(w -> new WishItemRow(
                        w.getId(),
                        w.getName(),
                        w.getPrice(),
                        w.getExpectedPrice(),
                        w.getAddedOn(),
                        w.getReason(),
                        w.getPriority(),
                        w.getUrl(),
                        w.getNote(),
                        w.getExcludeFromExpenses(),
                        w.getStatus(),
                        w.getClosedOn(),
                        w.getPaidPrice(),
                        w.getDropReason(),
                        w.getCreatedAt(),
                        w.getUpdatedAt()));

        WishlistSettingsRow settings = dsl.selectFrom(WISHLIST_SETTINGS)
                .fetchOptional(r -> new WishlistSettingsRow(
                        r.getNoticeDays(), r.getLongDays(), r.getPlannedCategoryId(), r.getUpdatedAt()))
                .orElseGet(() -> new WishlistSettingsRow(90, 365, null, OffsetDateTime.now(clock)));

        return new Snapshot(
                FORMAT_VERSION, OffsetDateTime.now(clock), accounts, categories, bookings, wishItems, settings);
    }
}
