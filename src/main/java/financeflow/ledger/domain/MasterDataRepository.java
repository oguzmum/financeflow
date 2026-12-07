package financeflow.ledger.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/** Port for accounts and categories. The database enforces the single-row and hierarchy rules (er-mvp.md). */
public interface MasterDataRepository {

    long insertAccount(NewAccount account);

    long insertCategory(NewCategory category);

    /** The account and its direct sub-accounts. */
    List<AccountRef> group(long accountId);

    void setClosedOn(long accountId, LocalDate closedOn);

    /** @return false if the category doesn't exist */
    boolean setArchived(long categoryId, boolean archived);

    /** Any booking dated after {@code date} with this account on either side. */
    boolean hasBookingsAfter(long accountId, LocalDate date);

    Optional<AccountDetails> account(long id);

    List<AccountDetails> accounts();

    void updateAccount(long id, String name, AccountKind kind, AccountScope scope);

    boolean hasSubAccounts(long accountId);

    /** Any booking with this account on either side. */
    boolean hasBookings(long accountId);

    void deleteAccount(long id);

    /** Sets or clears the annual-costs mark; setting it clears it on every other account first (WP-55). */
    void setAnnualCostsReserve(long accountId, boolean reserve);

    Optional<CategoryDetails> category(long id);

    List<CategoryDetails> categories();

    void updateCategory(long id, String name, CostType costType, boolean archived);

    boolean hasSubcategories(long categoryId);

    boolean categoryHasBookings(long categoryId);

    void deleteCategory(long id);

    /**
     * Gives a subcategory a new main category (ADR-0004 rule 6, WP-45). Kind and the hierarchy columns stay the same.
     *
     * @param archived the subcategory's own archived flag after the move
     */
    void moveCategory(long id, long parentId, boolean archived);

    /** No accounts, categories or bookings at all. */
    boolean isLedgerEmpty();
}
