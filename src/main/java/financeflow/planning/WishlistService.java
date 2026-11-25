package financeflow.planning;

import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISHLIST_SETTINGS_INVALID;
import static financeflow.planning.domain.WishlistRuleViolation.Rule.WISH_NOT_FOUND;

import financeflow.ledger.CategoryService;
import financeflow.ledger.domain.CategoryDetails;
import financeflow.ledger.domain.CategoryKind;
import financeflow.ledger.domain.LedgerRuleViolation;
import financeflow.planning.domain.PlannedWishlist;
import financeflow.planning.domain.WishDraft;
import financeflow.planning.domain.WishItem;
import financeflow.planning.domain.WishStatus;
import financeflow.planning.domain.WishlistRepository;
import financeflow.planning.domain.WishlistRuleViolation;
import financeflow.planning.domain.WishlistSettings;
import financeflow.shared.Money;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the wishlist (WP-48, FR-WL-1 to FR-WL-3) and the planned wishlist expense that {@code reporting} reads.
 * Loads, calls the domain, saves; owns the transaction. "Today" is the date in Europe/Berlin.
 */
@Service
@Transactional
public class WishlistService {

    static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private final WishlistRepository wishes;
    private final CategoryService categories;
    private final Clock clock;

    WishlistService(WishlistRepository wishes, CategoryService categories, ObjectProvider<Clock> clock) {
        this.wishes = wishes;
        this.categories = categories;
        this.clock = clock.getIfAvailable(() -> Clock.system(ZONE));
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE));
    }

    /** Every wish of every status, by ID. */
    @Transactional(readOnly = true)
    public List<WishItem> list() {
        return wishes.all();
    }

    @Transactional(readOnly = true)
    public WishItem get(long id) {
        return wishes.find(id)
                .orElseThrow(() -> new WishlistRuleViolation(WISH_NOT_FOUND, "Den Wunsch " + id + " gibt es nicht."));
    }

    public WishItem create(WishDraft draft) {
        draft.checkNew(today());
        return get(wishes.insert(draft));
    }

    /**
     * New content. For a bought wish, {@code paidPrice} and {@code boughtOn} change the purchase too ({@code null}
     * keeps it); for other statuses they are ignored.
     */
    public WishItem update(long id, WishDraft draft, Money paidPrice, LocalDate boughtOn) {
        LocalDate today = today();
        WishItem item = get(id).edit(draft, today);
        if (item.status() == WishStatus.BOUGHT && (paidPrice != null || boughtOn != null)) {
            item = item.editPurchase(paidPrice, boughtOn, today);
        }
        wishes.update(item);
        return get(id);
    }

    /** Allowed in every status; removes the wish from the history too. */
    public void delete(long id) {
        if (!wishes.delete(id)) {
            throw new WishlistRuleViolation(WISH_NOT_FOUND, "Den Wunsch " + id + " gibt es nicht.");
        }
    }

    /** @param paidPrice default: the counted price; @param on default: today */
    public WishItem buy(long id, Money paidPrice, LocalDate on) {
        wishes.update(get(id).buy(paidPrice, on, today()));
        return get(id);
    }

    public WishItem drop(long id, LocalDate on, String reason) {
        wishes.update(get(id).drop(on, reason, today()));
        return get(id);
    }

    public WishItem reopen(long id) {
        wishes.update(get(id).reopen());
        return get(id);
    }

    @Transactional(readOnly = true)
    public WishlistSettings settings() {
        return wishes.settings();
    }

    /** The planned category must be an expense category (main or sub); archived is fine. */
    public WishlistSettings updateSettings(WishlistSettings settings) {
        if (settings.plannedCategoryId() != null) {
            CategoryDetails category;
            try {
                category = categories.get(settings.plannedCategoryId());
            } catch (LedgerRuleViolation e) {
                throw new WishlistRuleViolation(WISHLIST_SETTINGS_INVALID, e.getMessage());
            }
            if (category.kind() != CategoryKind.EXPENSE) {
                throw new WishlistRuleViolation(
                        WISHLIST_SETTINGS_INVALID,
                        "„" + category.name() + "“ ist keine Ausgabenkategorie. Geplante Ausgaben brauchen eine.");
            }
        }
        wishes.saveSettings(settings);
        return wishes.settings();
    }

    /**
     * The planned wishlist expense of the current month (read by {@code reporting}): open wishes not excluded, by
     * counted price, with the chosen category.
     */
    @Transactional(readOnly = true)
    public PlannedWishlist plannedExpense() {
        return PlannedWishlist.of(wishes.all(), wishes.settings().plannedCategoryId(), YearMonth.from(today()));
    }

    /**
     * A category merge moved everything from {@code fromId} to {@code toId}: the planned category follows. Meant for
     * the re-point port of the category merge (WP-45); runs in the caller's transaction.
     */
    public void repointPlannedCategory(long fromId, long toId) {
        wishes.repointPlannedCategory(fromId, toId);
    }
}
