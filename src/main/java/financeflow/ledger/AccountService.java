package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_ALREADY_CLOSED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_BALANCE_NOT_ZERO;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_NOT_FOUND;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_AFTER_ACCOUNT_CLOSED;

import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.BookingRepository;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewAccount;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases for accounts (ADR-0003). Hierarchy and scope rules are enforced by the database (er-mvp.md A1-A7). */
@Service
@Transactional
public class AccountService {

    private final MasterDataRepository masterData;
    private final BookingRepository bookings;

    AccountService(MasterDataRepository masterData, BookingRepository bookings) {
        this.masterData = masterData;
        this.bookings = bookings;
    }

    /** Creates an open account. */
    public long create(NewAccount account) {
        return masterData.insertAccount(account);
    }

    /**
     * Closes an account on {@code closedOn} (FR-ACC-0, one-way). Closing a parent closes its open sub-accounts in the
     * same step, all-or-nothing (ADR-0003 rule 15). Every account in the group must be at balance 0 and have no
     * bookings after the date (rules 13-14).
     */
    public void close(long accountId, LocalDate closedOn) {
        AccountRef account = bookings.findAccount(accountId)
                .orElseThrow(
                        () -> new LedgerRuleViolation(ACCOUNT_NOT_FOUND, "account " + accountId + " doesn't exist"));
        if (account.isClosed()) {
            throw new LedgerRuleViolation(
                    ACCOUNT_ALREADY_CLOSED,
                    "account '" + account.name() + "' was already closed on " + account.closedOn());
        }
        List<AccountRef> toClose =
                masterData.group(accountId).stream().filter(a -> !a.isClosed()).toList();
        for (AccountRef a : toClose) {
            if (masterData.hasBookingsAfter(a.id(), closedOn)) {
                throw new LedgerRuleViolation(
                        BOOKING_AFTER_ACCOUNT_CLOSED,
                        "account '" + a.name() + "' has bookings after " + closedOn + "; it can't be closed then");
            }
            Money balance = bookings.balance(a.id());
            if (!balance.isZero()) {
                throw new LedgerRuleViolation(
                        ACCOUNT_BALANCE_NOT_ZERO,
                        "account '" + a.name() + "' is at " + balance + ", not 0; it can't be closed");
            }
        }
        toClose.forEach(a -> masterData.setClosedOn(a.id(), closedOn));
    }
}
