package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.WISHLIST_SETTINGS;
import static financeflow.ledger.schema.Tables.WISH_ITEM;

import financeflow.ledger.schema.tables.records.WishItemRecord;
import financeflow.planning.domain.Priority;
import financeflow.planning.domain.WishDraft;
import financeflow.planning.domain.WishItem;
import financeflow.planning.domain.WishStatus;
import financeflow.planning.domain.WishlistRepository;
import financeflow.planning.domain.WishlistSettings;
import financeflow.shared.Money;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link WishlistRepository}. Amounts are stored as cents (ADR-0001). */
@Repository
class JooqWishlistRepository implements WishlistRepository {

    private static final short SETTINGS_ROW = 1;

    private final DSLContext dsl;

    JooqWishlistRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public long insert(WishDraft draft) {
        WishItemRecord record = dsl.newRecord(WISH_ITEM);
        content(record, draft);
        record.setStatus(text(WishStatus.OPEN));
        record.store();
        return record.getId();
    }

    @Override
    public Optional<WishItem> find(long id) {
        return dsl.selectFrom(WISH_ITEM).where(WISH_ITEM.ID.eq(id)).fetchOptional(JooqWishlistRepository::toDomain);
    }

    @Override
    public List<WishItem> all() {
        return dsl.selectFrom(WISH_ITEM).orderBy(WISH_ITEM.ID).fetch(JooqWishlistRepository::toDomain);
    }

    @Override
    public void update(WishItem item) {
        WishItemRecord record = dsl.newRecord(WISH_ITEM);
        content(record, item.content());
        record.setStatus(text(item.status()));
        record.setClosedOn(item.closedOn());
        record.setPaidPrice(cents(item.paidPrice()));
        record.setDropReason(item.dropReason());
        dsl.update(WISH_ITEM).set(record).where(WISH_ITEM.ID.eq(item.id())).execute();
    }

    @Override
    public boolean delete(long id) {
        return dsl.deleteFrom(WISH_ITEM).where(WISH_ITEM.ID.eq(id)).execute() == 1;
    }

    @Override
    public WishlistSettings settings() {
        return dsl.selectFrom(WISHLIST_SETTINGS)
                .where(WISHLIST_SETTINGS.ID.eq(SETTINGS_ROW))
                .fetchOptional(r -> new WishlistSettings(r.getNoticeDays(), r.getLongDays(), r.getPlannedCategoryId()))
                .orElse(WishlistSettings.DEFAULTS);
    }

    /** Upsert: the migration creates the row, but a missing one (e.g. a truncated table) is recreated. */
    @Override
    public void saveSettings(WishlistSettings settings) {
        dsl.insertInto(WISHLIST_SETTINGS)
                .set(WISHLIST_SETTINGS.ID, SETTINGS_ROW)
                .set(WISHLIST_SETTINGS.NOTICE_DAYS, settings.noticeDays())
                .set(WISHLIST_SETTINGS.LONG_DAYS, settings.longDays())
                .set(WISHLIST_SETTINGS.PLANNED_CATEGORY_ID, settings.plannedCategoryId())
                .onConflict(WISHLIST_SETTINGS.ID)
                .doUpdate()
                .set(WISHLIST_SETTINGS.NOTICE_DAYS, settings.noticeDays())
                .set(WISHLIST_SETTINGS.LONG_DAYS, settings.longDays())
                .set(WISHLIST_SETTINGS.PLANNED_CATEGORY_ID, settings.plannedCategoryId())
                .execute();
    }

    @Override
    public void repointPlannedCategory(long fromId, long toId) {
        dsl.update(WISHLIST_SETTINGS)
                .set(WISHLIST_SETTINGS.PLANNED_CATEGORY_ID, toId)
                .where(WISHLIST_SETTINGS.PLANNED_CATEGORY_ID.eq(fromId))
                .execute();
    }

    private static void content(WishItemRecord record, WishDraft draft) {
        record.setName(draft.name());
        record.setPrice(draft.price().cents());
        record.setExpectedPrice(cents(draft.expectedPrice()));
        record.setAddedOn(draft.addedOn());
        record.setReason(draft.reason());
        record.setPriority(text(draft.priority()));
        record.setUrl(draft.url());
        record.setNote(draft.note());
        record.setExcludeFromExpenses(draft.excludeFromExpenses());
    }

    private static WishItem toDomain(WishItemRecord r) {
        WishDraft content = new WishDraft(
                r.getName(),
                Money.ofCents(r.getPrice()),
                money(r.getExpectedPrice()),
                r.getAddedOn(),
                r.getReason(),
                Priority.valueOf(r.getPriority().toUpperCase(Locale.ROOT)),
                r.getUrl(),
                r.getNote(),
                r.getExcludeFromExpenses());
        return new WishItem(
                r.getId(),
                content,
                WishStatus.valueOf(r.getStatus().toUpperCase(Locale.ROOT)),
                r.getClosedOn(),
                money(r.getPaidPrice()),
                r.getDropReason());
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }

    private static Money money(Long cents) {
        return cents == null ? null : Money.ofCents(cents);
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
