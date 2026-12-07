package financeflow.ledger.persistence;

import static financeflow.ledger.schema.Tables.ACCOUNT;
import static financeflow.ledger.schema.Tables.BOOKING;
import static financeflow.ledger.schema.Tables.CATEGORY;

import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.AccountScope;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.CostType;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewAccount;
import financeflow.ledger.domain.NewCategory;
import financeflow.ledger.schema.tables.records.AccountRecord;
import financeflow.ledger.schema.tables.records.CategoryRecord;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
    public Optional<AccountDetails> account(long id) {
        return dsl.selectFrom(ACCOUNT).where(ACCOUNT.ID.eq(id)).fetchOptional(JooqMasterDataRepository::toAccount);
    }

    @Override
    public List<AccountDetails> accounts() {
        return dsl.selectFrom(ACCOUNT).orderBy(ACCOUNT.ID).fetch(JooqMasterDataRepository::toAccount);
    }

    @Override
    public void updateAccount(long id, String name, AccountKind kind, AccountScope scope) {
        // A top-level account's new scope cascades to its sub-accounts (FK ON UPDATE CASCADE, er-mvp.md A5)
        dsl.update(ACCOUNT)
                .set(ACCOUNT.NAME, name)
                .set(ACCOUNT.KIND, text(kind))
                .set(ACCOUNT.SCOPE, text(scope))
                .where(ACCOUNT.ID.eq(id))
                .execute();
    }

    @Override
    public void setAnnualCostsReserve(long accountId, boolean reserve) {
        if (reserve) {
            dsl.update(ACCOUNT)
                    .set(ACCOUNT.ANNUAL_COSTS_RESERVE, false)
                    .where(ACCOUNT.ANNUAL_COSTS_RESERVE.isTrue().and(ACCOUNT.ID.ne(accountId)))
                    .execute();
        }
        dsl.update(ACCOUNT)
                .set(ACCOUNT.ANNUAL_COSTS_RESERVE, reserve)
                .where(ACCOUNT.ID.eq(accountId))
                .execute();
    }

    @Override
    public boolean hasSubAccounts(long accountId) {
        return dsl.fetchExists(ACCOUNT, ACCOUNT.PARENT_ID.eq(accountId));
    }

    @Override
    public boolean hasBookings(long accountId) {
        return dsl.fetchExists(BOOKING, BOOKING.ACCOUNT_ID.eq(accountId).or(BOOKING.TO_ACCOUNT_ID.eq(accountId)));
    }

    @Override
    public void deleteAccount(long id) {
        dsl.deleteFrom(ACCOUNT).where(ACCOUNT.ID.eq(id)).execute();
    }

    @Override
    public Optional<CategoryDetails> category(long id) {
        return dsl.selectFrom(CATEGORY).where(CATEGORY.ID.eq(id)).fetchOptional(JooqMasterDataRepository::toCategory);
    }

    @Override
    public List<CategoryDetails> categories() {
        return dsl.selectFrom(CATEGORY).orderBy(CATEGORY.ID).fetch(JooqMasterDataRepository::toCategory);
    }

    @Override
    public void updateCategory(long id, String name, CostType costType, boolean archived) {
        dsl.update(CATEGORY)
                .set(CATEGORY.NAME, name)
                .set(CATEGORY.COST_TYPE, costType == null ? null : text(costType))
                .set(CATEGORY.ARCHIVED, archived)
                .where(CATEGORY.ID.eq(id))
                .execute();
    }

    @Override
    public boolean hasSubcategories(long categoryId) {
        return dsl.fetchExists(CATEGORY, CATEGORY.PARENT_ID.eq(categoryId));
    }

    @Override
    public boolean categoryHasBookings(long categoryId) {
        return dsl.fetchExists(BOOKING, BOOKING.CATEGORY_ID.eq(categoryId));
    }

    @Override
    public void deleteCategory(long id) {
        dsl.deleteFrom(CATEGORY).where(CATEGORY.ID.eq(id)).execute();
    }

    @Override
    public void moveCategory(long id, long parentId, boolean archived) {
        dsl.update(CATEGORY)
                .set(CATEGORY.PARENT_ID, parentId)
                .set(CATEGORY.ARCHIVED, archived)
                .where(CATEGORY.ID.eq(id))
                .execute();
    }

    @Override
    public boolean isLedgerEmpty() {
        return !dsl.fetchExists(ACCOUNT) && !dsl.fetchExists(CATEGORY) && !dsl.fetchExists(BOOKING);
    }

    private static AccountDetails toAccount(AccountRecord r) {
        return new AccountDetails(
                r.getId(),
                r.getName(),
                AccountKind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                AccountScope.valueOf(r.getScope().toUpperCase(Locale.ROOT)),
                r.getParentId(),
                r.getClosedOn(),
                r.getAnnualCostsReserve());
    }

    private static CategoryDetails toCategory(CategoryRecord r) {
        return new CategoryDetails(
                r.getId(),
                r.getName(),
                CategoryKind.valueOf(r.getKind().toUpperCase(Locale.ROOT)),
                r.getParentId(),
                r.getCostType() == null
                        ? null
                        : CostType.valueOf(r.getCostType().toUpperCase(Locale.ROOT)),
                r.getArchived());
    }

    private static String text(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
