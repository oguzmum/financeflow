package financeflow.ledger;

import static financeflow.ledger.domain.LedgerRuleViolation.Rule.ACCOUNT_NOT_FOUND;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_AFTER_ACCOUNT_CLOSED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.BOOKING_NOT_FOUND;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CAPTURE_KEY_REUSED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_ARCHIVED;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_KIND_MISMATCH;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CATEGORY_NOT_FOUND;
import static financeflow.ledger.domain.LedgerRuleViolation.Rule.CLOSED_ACCOUNT_BALANCE_CHANGED;

import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountRef;
import financeflow.ledger.domain.Booking;
import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.BookingRepository;
import financeflow.ledger.domain.BookingStats;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.CategoryRef;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.ledger.domain.MasterDataRepository;
import financeflow.ledger.domain.StoredBooking;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases for writing bookings (WP-35, FR-TX-1 to FR-TX-3, FR-ACC-8). Every method runs in one transaction: a rule
 * violation rolls back everything, including a write that was already sent to the database.
 *
 * <p>Rules checked here, because they need other rows (er-mvp.md A8, B7, C7; ADR-0003 rules 13-14):
 *
 * <ul>
 *   <li>accounts and categories exist, the category's kind matches the booking's kind;
 *   <li>no new use of an archived category;
 *   <li>no booking dated after an account's {@code closedOn};
 *   <li>a closed account's balance stays 0: any create, edit or delete that would change it is rejected.
 * </ul>
 *
 * <p>Concurrent edits of the same booking (two tabs): last write wins, accepted as a risk for a single user (WP-35).
 * Every overwritten state is still in {@code booking_history}.
 */
@Service
@Transactional
public class BookingService {

    /** At most this many bookings per re-assignment (WP-45). */
    public static final int REASSIGN_MAX = 5_000;

    private final BookingRepository repository;
    private final MasterDataRepository masterData;

    BookingService(BookingRepository repository, MasterDataRepository masterData) {
        this.repository = repository;
        this.masterData = masterData;
    }

    /**
     * Moves the selected bookings of one category to another active category of the same kind (WP-45, the split
     * tool, ADR-0004 rule 8). All or nothing: one unknown booking, or one from another category, and nothing changes.
     * A category change never changes a balance, so bookings on closed accounts are moved too.
     *
     * @param dryRun only compute the preview, change nothing
     * @return count, sum and the cost-type change, the same for the dry run and the real call
     */
    public RestructurePreview reassignCategory(Collection<Long> bookingIds, long targetCategoryId, boolean dryRun) {
        Set<Long> ids = new LinkedHashSet<>(bookingIds);
        if (ids.isEmpty()) {
            throw CategoryService.invalid("Keine Buchungen ausgewählt.");
        }
        if (ids.size() > REASSIGN_MAX) {
            throw CategoryService.invalid("Höchstens " + REASSIGN_MAX + " Buchungen auf einmal umbuchen.");
        }
        Map<Long, Long> categories = repository.categoriesOf(ids);
        for (long id : ids) {
            if (!categories.containsKey(id)) {
                throw new LedgerRuleViolation(BOOKING_NOT_FOUND, "Die Buchung " + id + " gibt es nicht (mehr).");
            }
        }
        Set<Long> sources = new HashSet<>(categories.values());
        if (sources.size() != 1 || sources.contains(0L)) {
            throw CategoryService.invalid("Alle Buchungen müssen aus derselben Kategorie stammen.");
        }
        long sourceId = sources.iterator().next();
        CategoryTree tree = new CategoryTree(masterData.categories());
        CategoryDetails source = tree.get(sourceId);
        CategoryDetails target = tree.get(targetCategoryId);
        if (sourceId == targetCategoryId) {
            throw CategoryService.invalid("Die Buchungen liegen schon in „" + tree.path(target) + "“.");
        }
        tree.checkTarget(source, target);

        BookingStats stats = repository.statsByIds(ids);
        RestructurePreview preview = new RestructurePreview(
                new RestructurePreview.Named(source.id(), tree.path(source)),
                new RestructurePreview.Named(target.id(), tree.path(target)),
                stats,
                0,
                0,
                List.of(),
                tree.costTypeChange(source, target, stats.count()),
                tree.shiftingMains(source, target, stats.count()),
                false);
        if (dryRun) {
            return preview;
        }
        int moved = repository.reassignCategory(ids, sourceId, targetCategoryId);
        if (moved != ids.size()) {
            // A booking changed between the check and the update: roll back everything
            throw CategoryService.changed();
        }
        return preview;
    }

    /**
     * Creates a booking (FR-TX-1, FR-TX-2). Idempotent per capture key (QA-12): calling it again with the same key and
     * the same content returns the existing booking's id instead of creating a second one.
     *
     * @param captureKey one key per capture form, generated by the client; {@code null} only for imports
     * @return the booking's id
     * @throws LedgerRuleViolation if a rule is broken, or the key was already used for a different booking
     */
    public long create(Booking booking, UUID captureKey) {
        if (captureKey != null) {
            Optional<Long> existing = existingCapture(captureKey, booking);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        checkReferences(booking, null);

        Optional<Long> id = repository.insert(booking, captureKey);
        if (id.isEmpty()) {
            // A parallel request with the same key won the race between the lookup above and the insert
            return existingCapture(captureKey, booking).orElseThrow();
        }
        checkClosedAccountsBalanced(booking.accountIds());
        return id.get();
    }

    /**
     * Checks whether {@code booking} could be created now, without writing anything: accounts and category exist, the
     * category's kind matches and it isn't archived, no account is closed on the booking's date. Used by templates
     * that produce bookings later (standing orders, ADR-0009 §1), so they are rejected when saved, not only when booked.
     *
     * @throws LedgerRuleViolation with the same rule and message {@link #create} would throw
     */
    @Transactional(readOnly = true)
    public void check(Booking booking) {
        checkReferences(booking, null);
    }

    /**
     * Creates a booking of an import (ADR-0013 §4). History may use an archived category, and a closed account passes
     * through other balances while its bookings are written one by one. The caller must check {@link
     * #unbalancedClosedAccounts} before it commits.
     *
     * @return the booking's id
     * @throws LedgerRuleViolation if a rule is broken, e.g. the date is after the account's closing date
     */
    public long createImported(Booking booking) {
        checkReferences(booking, null, true);
        return repository.insert(booking, null).orElseThrow();
    }

    /**
     * Deletes a booking that an import replaces (ADR-0013 §4). Like {@link #createImported}, the caller must check
     * {@link #unbalancedClosedAccounts} before it commits.
     */
    public void deleteReplaced(long id) {
        load(id);
        repository.delete(id);
    }

    /** The closed accounts whose balance isn't 0, with that balance: must be empty after an import (ADR-0003). */
    @Transactional(readOnly = true)
    public Map<String, Money> unbalancedClosedAccounts() {
        Map<String, Money> result = new LinkedHashMap<>();
        for (AccountDetails account : masterData.accounts()) {
            if (account.isClosed()) {
                Money balance = repository.balance(account.id());
                if (!balance.isZero()) {
                    result.put(account.name(), balance);
                }
            }
        }
        return result;
    }

    /** Replaces a booking's content (FR-TX-3). Kind changes are allowed, e.g. an expense that was really a transfer. */
    public void edit(long id, Booking booking) {
        StoredBooking old = load(id);
        checkReferences(booking, old.booking());

        repository.update(id, booking);

        Set<Long> touched = new HashSet<>(old.booking().accountIds());
        touched.addAll(booking.accountIds());
        checkClosedAccountsBalanced(touched);
    }

    /** Deletes a booking for good (FR-TX-3). Its last state stays in {@code booking_history}. */
    public void delete(long id) {
        StoredBooking old = load(id);

        repository.delete(id);

        checkClosedAccountsBalanced(old.booking().accountIds());
    }

    /**
     * Balance correction (FR-ACC-8, ADR-0003 rule 7): books the difference between the account's balance on
     * {@code date} and the real balance I counted.
     *
     * @return the correction's id, or empty if the balance already matches (a correction of 0 isn't a booking)
     */
    public Optional<Long> correctBalance(
            long accountId, LocalDate date, Money realBalance, String note, UUID captureKey) {
        if (captureKey != null) {
            // A retry after the correction was booked: the difference is 0 by now, so return the booked correction
            Optional<StoredBooking> earlier = repository.findByCaptureKey(captureKey);
            if (earlier.isPresent()) {
                Booking b = earlier.get().booking();
                if (b.kind() != BookingKind.CORRECTION
                        || b.accountId() != accountId
                        || !b.date().equals(date)) {
                    throw new LedgerRuleViolation(
                            CAPTURE_KEY_REUSED,
                            "Diese Erfassung wurde schon mit anderem Inhalt gespeichert. Bitte das Formular neu öffnen.");
                }
                return Optional.of(earlier.get().id());
            }
        }
        Money difference = realBalance.minus(balance(accountId, date));
        if (difference.isZero()) {
            return Optional.empty();
        }
        CorrectionDirection direction =
                difference.isPositive() ? CorrectionDirection.INCREASE : CorrectionDirection.DECREASE;
        Money amount = difference.isPositive() ? difference : difference.negate();
        return Optional.of(create(Booking.correction(date, amount, accountId, direction, note, null), captureKey));
    }

    /** The account's balance over all bookings dated up to {@code asOf} (ADR-0002 §4). */
    @Transactional(readOnly = true)
    public Money balance(long accountId, LocalDate asOf) {
        account(accountId);
        return repository.balance(accountId, asOf);
    }

    // --- rules -------------------------------------------------------------------------------------------------------

    private Optional<Long> existingCapture(UUID captureKey, Booking booking) {
        return repository.findByCaptureKey(captureKey).map(existing -> {
            if (!existing.booking().equals(booking)) {
                throw new LedgerRuleViolation(
                        CAPTURE_KEY_REUSED,
                        "Diese Erfassung wurde schon mit anderem Inhalt gespeichert. Bitte das Formular neu öffnen.");
            }
            return existing.id();
        });
    }

    /** @param old the booking before an edit, or {@code null} on create */
    private void checkReferences(Booking booking, Booking old) {
        checkReferences(booking, old, false);
    }

    private void checkReferences(Booking booking, Booking old, boolean archivedAllowed) {
        for (long accountId : booking.accountIds()) {
            AccountRef account = account(accountId);
            if (account.isClosed() && booking.date().isAfter(account.closedOn())) {
                throw new LedgerRuleViolation(
                        BOOKING_AFTER_ACCOUNT_CLOSED,
                        "Das Konto „" + account.name() + "“ ist seit dem " + GermanText.date(account.closedOn())
                                + " geschlossen. Danach sind keine Buchungen mehr möglich.");
            }
        }
        if (booking.categoryId() != null) {
            CategoryRef category = repository
                    .findCategory(booking.categoryId())
                    .orElseThrow(() -> new LedgerRuleViolation(
                            CATEGORY_NOT_FOUND, "Die Kategorie " + booking.categoryId() + " gibt es nicht."));
            if (category.kind() != categoryKindOf(booking.kind())) {
                throw new LedgerRuleViolation(
                        CATEGORY_KIND_MISMATCH,
                        "„" + category.name() + "“ ist eine " + GermanText.category(category.kind())
                                + " und passt nicht zu einer " + GermanText.booking(booking.kind()) + ".");
            }
            // C7: archived categories aren't offered any more, but existing bookings may keep theirs
            boolean keepsItsCategory = old != null && booking.categoryId().equals(old.categoryId());
            if (category.archived() && !keepsItsCategory && !archivedAllowed) {
                throw new LedgerRuleViolation(
                        CATEGORY_ARCHIVED, "Die Kategorie „" + category.name() + "“ ist archiviert.");
            }
        }
    }

    /**
     * ADR-0003 rules 13-14: a closed account was closed at balance 0 and has nothing after its closing date, so its
     * balance must still be 0 after any write. Checked after the write, inside the transaction, so it sees the result.
     */
    private void checkClosedAccountsBalanced(Set<Long> accountIds) {
        for (long accountId : accountIds) {
            AccountRef account = account(accountId);
            if (account.isClosed()) {
                Money balance = repository.balance(accountId);
                if (!balance.isZero()) {
                    throw new LedgerRuleViolation(
                            CLOSED_ACCOUNT_BALANCE_CHANGED,
                            "Das Konto „" + account.name()
                                    + "“ ist geschlossen und muss bei 0,00 € bleiben. Mit dieser Änderung stünde es bei "
                                    + GermanText.money(balance) + ".");
                }
            }
        }
    }

    private StoredBooking load(long id) {
        return repository
                .find(id)
                .orElseThrow(() ->
                        new LedgerRuleViolation(BOOKING_NOT_FOUND, "Die Buchung " + id + " gibt es nicht (mehr)."));
    }

    private AccountRef account(long id) {
        return repository
                .findAccount(id)
                .orElseThrow(() -> new LedgerRuleViolation(ACCOUNT_NOT_FOUND, "Das Konto " + id + " gibt es nicht."));
    }

    private static CategoryKind categoryKindOf(BookingKind kind) {
        return switch (kind) {
            case INCOME -> CategoryKind.INCOME;
            case EXPENSE -> CategoryKind.EXPENSE;
            case TRANSFER, CORRECTION -> throw new IllegalArgumentException(kind + " has no category");
        };
    }
}
