package financeflow.ledger.web;

import static financeflow.ledger.web.ApiMapping.lower;
import static financeflow.ledger.web.ApiMapping.toDomain;

import financeflow.ledger.AccountService;
import financeflow.ledger.BookingService;
import financeflow.ledger.CaptureSettings;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.NewAccount;
import financeflow.shared.Money;
import generated.financeflow.api.AccountsApi;
import generated.financeflow.api.model.Account;
import generated.financeflow.api.model.AccountClosure;
import generated.financeflow.api.model.AccountCreate;
import generated.financeflow.api.model.AccountKind;
import generated.financeflow.api.model.AccountUpdate;
import generated.financeflow.api.model.BalanceCorrectionCreate;
import generated.financeflow.api.model.BalanceCorrectionResult;
import generated.financeflow.api.model.Scope;
import java.text.Collator;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Accounts (WP-26): master data, balances, closing, balance corrections. */
@RestController
@RequestMapping("/api")
class AccountsController implements AccountsApi {

    private static final Collator GERMAN = Collator.getInstance(Locale.GERMAN);

    private final AccountService accounts;
    private final BookingService bookings;
    private final LedgerQueries queries;
    private final CaptureSettings capture;

    AccountsController(
            AccountService accounts, BookingService bookings, LedgerQueries queries, CaptureSettings capture) {
        this.accounts = accounts;
        this.bookings = bookings;
        this.queries = queries;
        this.capture = capture;
    }

    /** Top-level accounts by name, each followed by its sub-accounts by name. */
    @Override
    public List<Account> listAccounts(LocalDate asOf) {
        List<AccountDetails> all = accounts.list();
        Map<Long, Money> balances = queries.balances(asOf != null ? asOf : ApiMapping.today());
        Comparator<AccountDetails> byName = Comparator.comparing(AccountDetails::name, GERMAN);
        List<Account> result = new ArrayList<>();
        all.stream().filter(AccountDetails::isTopLevel).sorted(byName).forEach(top -> {
            List<AccountDetails> subs = all.stream()
                    .filter(a -> Long.valueOf(top.id()).equals(a.parentId()))
                    .sorted(byName)
                    .toList();
            result.add(toApi(top, subs, balances));
            subs.forEach(sub -> result.add(toApi(sub, List.of(), balances)));
        });
        return result;
    }

    @Override
    public Account getAccount(Long accountId) {
        return view(accountId);
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public Account createAccount(AccountCreate body) {
        long id = accounts.create(new NewAccount(
                body.getName().strip(),
                toDomain(body.getKind(), financeflow.ledger.domain.AccountKind.class),
                toDomain(body.getScope(), financeflow.ledger.domain.AccountScope.class),
                body.getParentId()));
        if (Boolean.TRUE.equals(body.getAnnualCostsReserve())) {
            accounts.setAnnualCostsReserve(id, true);
        }
        return view(id);
    }

    @Override
    public Account updateAccount(Long accountId, AccountUpdate body) {
        accounts.update(
                accountId,
                body.getName() == null ? null : body.getName().strip(),
                toDomain(body.getKind(), financeflow.ledger.domain.AccountKind.class),
                toDomain(body.getScope(), financeflow.ledger.domain.AccountScope.class));
        if (body.getAnnualCostsReserve() != null) {
            accounts.setAnnualCostsReserve(accountId, body.getAnnualCostsReserve());
        }
        return view(accountId);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAccount(Long accountId) {
        accounts.delete(accountId);
    }

    /** Idempotent: closing again on the same date is a no-op (an HTTP retry must not fail). */
    @Override
    public Account closeAccount(Long accountId, AccountClosure body) {
        AccountDetails account = accounts.get(accountId);
        if (!(account.isClosed() && account.closedOn().equals(body.getClosedOn()))) {
            accounts.close(accountId, body.getClosedOn());
        }
        return view(accountId);
    }

    /** A correction is a booking: refused while capture is off (WP-53). */
    @Override
    public BalanceCorrectionResult correctBalance(UUID key, Long accountId, BalanceCorrectionCreate body) {
        capture.requireEnabled();
        BalanceCorrectionResult result = new BalanceCorrectionResult();
        bookings.correctBalance(
                        accountId,
                        body.getDate(),
                        Money.ofCents(body.getRealBalance()),
                        ApiMapping.trimToNull(body.getNote()),
                        key)
                .map(id -> queries.booking(id).orElseThrow())
                .ifPresent(b -> result.booking(ApiMapping.toApi(b)));
        return result;
    }

    private Account view(long accountId) {
        AccountDetails account = accounts.get(accountId);
        List<AccountDetails> subs = account.isTopLevel()
                ? accounts.list().stream()
                        .filter(a -> Long.valueOf(accountId).equals(a.parentId()))
                        .toList()
                : List.of();
        return toApi(account, subs, queries.balances(ApiMapping.today()));
    }

    private static Account toApi(AccountDetails a, List<AccountDetails> subs, Map<Long, Money> balances) {
        Money own = balances.getOrDefault(a.id(), Money.ZERO);
        Account account = new Account(
                        a.id(),
                        a.name(),
                        AccountKind.fromValue(lower(a.kind())),
                        Scope.fromValue(lower(a.scope())),
                        own.cents(),
                        a.annualCostsReserve())
                .parentId(a.parentId())
                .closedOn(a.closedOn());
        if (a.isTopLevel()) {
            Money group = own;
            for (AccountDetails sub : subs) {
                group = group.plus(balances.getOrDefault(sub.id(), Money.ZERO));
            }
            account.groupBalance(group.cents());
        }
        return account;
    }
}
