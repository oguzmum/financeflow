package financeflow.ledger.domain;

import java.time.LocalDate;
import java.util.List;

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

    /** No accounts, categories or bookings at all. */
    boolean isLedgerEmpty();
}
