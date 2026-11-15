package financeflow.ledger.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewAccount;
import financeflow.ledger.domain.NewCategory;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** jOOQ adapter for {@link MasterDataRepository}. Fills the hierarchy helper columns of er-mvp.md A3-A7 and C3. */
@Repository
class JooqMasterDataRepository implements MasterDataRepository {

    private final DSLContext dsl;

    JooqMasterDataRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public long insertAccount(NewAccount account) {
        boolean topLevel = account.parentId() == null;
        return dsl.insertInto(ACCOUNT)
                .set(ACCOUNT.NAME, account.name())
                .set(ACCOUNT.KIND, text(account.kind()))
                .set(ACCOUNT.SCOPE, text(account.scope()))
                .set(ACCOUNT.PARENT_ID, account.parentId())
                .set(ACCOUNT.IS_TOP_LEVEL, topLevel)
                .set(ACCOUNT.PARENT_IS_TOP, topLevel ? null : Boolean.TRUE)
                .returning(ACCOUNT.ID)
                .fetchSingle()
                .getId();
    }

    @Override
    public long insertCategory(NewCategory category) {
        boolean main = category.parentId() == null;
        return dsl.insertInto(CATEGORY)
                .set(CATEGORY.NAME, category.name())
                .set(CATEGORY.KIND, text(category.kind()))
                .set(CATEGORY.PARENT_ID, category.parentId())
                .set(CATEGORY.IS_MAIN, main)
                .set(CATEGORY.PARENT_IS_MAIN, main ? null : Boolean.TRUE)
                .set(CATEGORY.COST_TYPE, category.costType() == null ? null : text(category.costType()))
                .set(CATEGORY.ARCHIVED, category.archived())
                .returning(CATEGORY.ID)
                .fetchSingle()
                .getId();
    }

    @Override
    public List<AccountRef> group(long accountId) {
        return dsl.select(ACCOUNT.ID, ACCOUNT.NAME, ACCOUNT.CLOSED_ON)
                .from(ACCOUNT)
                .where(ACCOUNT.ID.eq(accountId).or(ACCOUNT.PARENT_ID.eq(accountId)))
                .orderBy(ACCOUNT.ID)
                .fetch(r -> new AccountRef(r.value1(), r.value2(), r.value3()));
    }

    @Override
    public void setClosedOn(long accountId, LocalDate closedOn) {
        dsl.update(ACCOUNT)
                .set(ACCOUNT.CLOSED_ON, closedOn)
                .where(ACCOUNT.ID.eq(accountId))
                .execute();
    }

    @Override
    public boolean setArchived(long categoryId, boolean archived) {
        return dsl.update(CATEGORY)
                        .set(CATEGORY.ARCHIVED, archived)
                        .where(CATEGORY.ID.eq(categoryId))
                        .execute()
                > 0;
    }

    @Override
    public boolean hasBookingsAfter(long accountId, LocalDate date) {
        return dsl.fetchExists(dsl.selectFrom(BOOKING)
                .where(BOOKING.ACCOUNT_ID.eq(accountId).or(BOOKING.TO_ACCOUNT_ID.eq(accountId)))
                .and(BOOKING.BOOKING_DATE.gt(date)));
    }

    @Override
    public boolean isLedgerEmpty() {
        return !dsl.fetchExists(ACCOUNT) && !dsl.fetchExists(CATEGORY) && !dsl.fetchExists(BOOKING);
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
