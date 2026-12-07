package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_ALREADY_CLOSED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_BALANCE_NOT_ZERO;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_INVALID;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_IN_USE;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_NOT_FOUND;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_AFTER_ACCOUNT_CLOSED;

import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.AccountScope;
import financeflow.ledger.domain.BookingRepository;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.NewAccount;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases for accounts (ADR-0003, FR-X-2). The database enforces the hierarchy and scope rules too (er-mvp.md
 * A1-A7); they are checked here first so a violation is a clear message instead of a constraint error.
 */
@Service
@Transactional
public class AccountService {

    private final MasterDataRepository masterData;
    private final BookingRepository bookings;

    AccountService(MasterDataRepository masterData, BookingRepository bookings) {
        this.masterData = masterData;
        this.bookings = bookings;
    }

    /**
     * Creates an open account. A sub-account's parent must be an open top-level account with the same scope (one
     * level only, ADR-0003). Names are unique, ignoring case.
     */
    public long create(NewAccount account) {
        checkNameIsFree(account.name(), null);
        if (account.parentId() != null) {
            AccountDetails parent = details(account.parentId());
            if (!parent.isTopLevel()) {
                throw invalid("„" + parent.name() + "“ ist selbst ein Unterkonto. Es gibt nur eine Ebene Unterkonten.");
            }
            if (parent.scope() != account.scope()) {
                throw invalid("Ein Unterkonto gehört immer zum selben Bereich wie sein Hauptkonto.");
            }
            if (parent.isClosed()) {
                throw invalid("Das Hauptkonto „" + parent.name() + "“ ist geschlossen.");
            }
        }
        return masterData.insertAccount(account);
    }

    /**
     * Changes name, kind or scope; {@code null} keeps the current value. Only a top-level account can change its
     * scope; its sub-accounts follow.
     */
    public void update(long accountId, String name, AccountKind kind, AccountScope scope) {
        AccountDetails account = details(accountId);
        if (name != null) {
            checkNameIsFree(name, accountId);
        }
        if (scope != null && scope != account.scope() && !account.isTopLevel()) {
            throw invalid("Ein Unterkonto gehört immer zum Bereich seines Hauptkontos. Ändere den Bereich dort.");
        }
        masterData.updateAccount(
                accountId,
                name != null ? name : account.name(),
                kind != null ? kind : account.kind(),
                scope != null ? scope : account.scope());
    }

    /**
     * Marks the account as the one the yearly costs are put aside on, or removes the mark (WP-55). Marking takes the
     * mark from any other account. A closed account can't be marked.
     */
    public void setAnnualCostsReserve(long accountId, boolean reserve) {
        AccountDetails account = details(accountId);
        if (reserve && account.isClosed()) {
            throw invalid("Das Konto „" + account.name() + "“ ist geschlossen und kann nicht das Konto für jährliche"
                    + " Kosten sein.");
        }
        if (account.annualCostsReserve() != reserve) {
            masterData.setAnnualCostsReserve(accountId, reserve);
        }
    }

    /** The account marked for the yearly costs, if any (WP-55). */
    @Transactional(readOnly = true)
    public Optional<Long> annualCostsReserve() {
        return masterData.accounts().stream()
                .filter(AccountDetails::annualCostsReserve)
                .map(AccountDetails::id)
                .findFirst();
    }

    /** Deletes an account without history (FR-X-2). One with bookings or sub-accounts must be closed instead. */
    public void delete(long accountId) {
        AccountDetails account = details(accountId);
        if (masterData.hasSubAccounts(accountId)) {
            throw new LedgerRuleViolation(
                    ACCOUNT_IN_USE, "Das Konto „" + account.name() + "“ hat Unterkonten und lässt sich nicht löschen.");
        }
        if (masterData.hasBookings(accountId)) {
            throw new LedgerRuleViolation(
                    ACCOUNT_IN_USE,
                    "Das Konto „" + account.name()
                            + "“ hat Buchungen und lässt sich nicht löschen. Schließe es stattdessen.");
        }
        masterData.deleteAccount(accountId);
    }

    /**
     * Closes an account on {@code closedOn} (FR-ACC-0, one-way). Closing a parent closes its open sub-accounts in the
     * same step, all-or-nothing (ADR-0003 rule 15). Every account in the group must be at balance 0 and have no
     * bookings after the date (rules 13-14).
     */
    public void close(long accountId, LocalDate closedOn) {
        AccountRef account = bookings.findAccount(accountId)
                .orElseThrow(
                        () -> new LedgerRuleViolation(ACCOUNT_NOT_FOUND, "Das Konto " + accountId + " gibt es nicht."));
        if (account.isClosed()) {
            throw new LedgerRuleViolation(
                    ACCOUNT_ALREADY_CLOSED,
                    "Das Konto „" + account.name() + "“ ist schon seit dem " + GermanText.date(account.closedOn())
                            + " geschlossen.");
        }
        List<AccountRef> toClose =
                masterData.group(accountId).stream().filter(a -> !a.isClosed()).toList();
        for (AccountRef a : toClose) {
            if (masterData.hasBookingsAfter(a.id(), closedOn)) {
                throw new LedgerRuleViolation(
                        BOOKING_AFTER_ACCOUNT_CLOSED,
                        "Das Konto „" + a.name() + "“ hat Buchungen nach dem " + GermanText.date(closedOn)
                                + " und lässt sich nicht zu diesem Datum schließen.");
            }
            Money balance = bookings.balance(a.id());
            if (!balance.isZero()) {
                throw new LedgerRuleViolation(
                        ACCOUNT_BALANCE_NOT_ZERO,
                        "Das Konto „" + a.name() + "“ steht bei " + GermanText.money(balance)
                                + ". Schließen geht nur bei 0,00 €.");
            }
        }
        toClose.forEach(a -> masterData.setClosedOn(a.id(), closedOn));
    }

    @Transactional(readOnly = true)
    public AccountDetails get(long accountId) {
        return details(accountId);
    }

    /** All accounts, closed ones included, in creation order. */
    @Transactional(readOnly = true)
    public List<AccountDetails> list() {
        return masterData.accounts();
    }

    private AccountDetails details(long accountId) {
        return masterData
                .account(accountId)
                .orElseThrow(
                        () -> new LedgerRuleViolation(ACCOUNT_NOT_FOUND, "Das Konto " + accountId + " gibt es nicht."));
    }

    private void checkNameIsFree(String name, Long ownId) {
        String lower = name.strip().toLowerCase(Locale.ROOT);
        boolean taken = masterData.accounts().stream()
                .anyMatch(a -> !Long.valueOf(a.id()).equals(ownId)
                        && a.name().strip().toLowerCase(Locale.ROOT).equals(lower));
        if (taken) {
            throw invalid("Ein Konto namens „" + name + "“ gibt es schon.");
        }
    }

    private static LedgerRuleViolation invalid(String message) {
        return new LedgerRuleViolation(ACCOUNT_INVALID, message);
    }
}
