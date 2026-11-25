package financeflow.planning.web;

import financeflow.planning.WishlistService;
import financeflow.planning.domain.Priority;
import financeflow.planning.domain.WishDraft;
import financeflow.planning.domain.WishItem;
import financeflow.planning.domain.WishStatus;
import financeflow.planning.domain.WishlistSettings;
import financeflow.planning.domain.WishlistSummary;
import financeflow.shared.Money;
import generated.financeflow.api.WishlistApi;
import generated.financeflow.api.model.WishBoughtYear;
import generated.financeflow.api.model.WishBuy;
import generated.financeflow.api.model.WishDrop;
import generated.financeflow.api.model.WishHighlight;
import generated.financeflow.api.model.WishItemInput;
import generated.financeflow.api.model.WishList;
import generated.financeflow.api.model.WishPriority;
import generated.financeflow.api.model.WishPriorityTotals;
import generated.financeflow.api.model.WishSummary;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Wishlist (WP-48, FR-WL-*): CRUD, buy/drop/reopen, settings; age and highlight computed per request. */
@RestController
@RequestMapping("/api")
class WishlistController implements WishlistApi {

    private final WishlistService wishlist;

    WishlistController(WishlistService wishlist) {
        this.wishlist = wishlist;
    }

    @Override
    public WishList listWishItems(generated.financeflow.api.model.WishStatus status) {
        WishStatus wanted = status == null ? WishStatus.OPEN : WishStatus.valueOf(status.name());
        LocalDate today = wishlist.today();
        WishlistSettings settings = wishlist.settings();
        List<WishItem> all = wishlist.list();
        List<generated.financeflow.api.model.WishItem> items = all.stream()
                .filter(w -> w.status() == wanted)
                .map(w -> toApi(w, settings, today))
                .toList();
        return new WishList(items, summary(WishlistSummary.of(all, today), settings));
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.WishItem createWishItem(WishItemInput body) {
        return view(wishlist.create(draft(body)));
    }

    @Override
    public generated.financeflow.api.model.WishItem getWishItem(Long wishId) {
        return view(wishlist.get(wishId));
    }

    @Override
    public generated.financeflow.api.model.WishItem updateWishItem(Long wishId, WishItemInput body) {
        return view(wishlist.update(wishId, draft(body), money(body.getPaidPrice()), body.getBoughtOn()));
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteWishItem(Long wishId) {
        wishlist.delete(wishId);
    }

    @Override
    public generated.financeflow.api.model.WishItem buyWishItem(Long wishId, WishBuy body) {
        Money paid = body == null ? null : money(body.getPaidPrice());
        LocalDate on = body == null ? null : body.getClosedOn();
        return view(wishlist.buy(wishId, paid, on));
    }

    @Override
    public generated.financeflow.api.model.WishItem dropWishItem(Long wishId, WishDrop body) {
        LocalDate on = body == null ? null : body.getClosedOn();
        String reason = body == null ? null : trimToNull(body.getDropReason());
        return view(wishlist.drop(wishId, on, reason));
    }

    @Override
    public generated.financeflow.api.model.WishItem reopenWishItem(Long wishId) {
        return view(wishlist.reopen(wishId));
    }

    @Override
    public generated.financeflow.api.model.WishlistSettings getWishlistSettings() {
        return toApi(wishlist.settings());
    }

    @Override
    public generated.financeflow.api.model.WishlistSettings updateWishlistSettings(
            generated.financeflow.api.model.WishlistSettings body) {
        return toApi(wishlist.updateSettings(
                new WishlistSettings(body.getNoticeDays(), body.getLongDays(), body.getPlannedCategoryId())));
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private WishDraft draft(WishItemInput body) {
        return new WishDraft(
                body.getName().strip(),
                Money.ofCents(body.getPrice()),
                money(body.getExpectedPrice()),
                body.getAddedOn() != null ? body.getAddedOn() : wishlist.today(),
                trimToNull(body.getReason()),
                body.getPriority() == null
                        ? Priority.MEDIUM
                        : Priority.valueOf(body.getPriority().name()),
                trimToNull(body.getUrl()),
                trimToNull(body.getNote()),
                Boolean.TRUE.equals(body.getExcludeFromExpenses()));
    }

    private generated.financeflow.api.model.WishItem view(WishItem item) {
        return toApi(item, wishlist.settings(), wishlist.today());
    }

    private static generated.financeflow.api.model.WishItem toApi(
            WishItem w, WishlistSettings settings, LocalDate today) {
        WishDraft c = w.content();
        return new generated.financeflow.api.model.WishItem(
                        w.id(),
                        c.name(),
                        c.price().cents(),
                        w.countedPrice().cents(),
                        c.addedOn(),
                        WishPriority.fromValue(lower(c.priority())),
                        c.excludeFromExpenses(),
                        generated.financeflow.api.model.WishStatus.fromValue(lower(w.status())),
                        w.ageDays(today),
                        w.ageText(today),
                        WishHighlight.fromValue(lower(w.highlight(settings, today))))
                .expectedPrice(cents(c.expectedPrice()))
                .reason(c.reason())
                .url(c.url())
                .note(c.note())
                .closedOn(w.closedOn())
                .paidPrice(cents(w.paidPrice()))
                .dropReason(w.dropReason());
    }

    private static WishSummary summary(WishlistSummary s, WishlistSettings settings) {
        return new WishSummary(
                        s.openCount(),
                        s.boughtCount(),
                        s.droppedCount(),
                        s.openListTotal().cents(),
                        s.openCountedTotal().cents(),
                        s.plannedExpense().cents(),
                        new WishPriorityTotals(
                                s.perPriority().get(Priority.HIGH).cents(),
                                s.perPriority().get(Priority.MEDIUM).cents(),
                                s.perPriority().get(Priority.LOW).cents()),
                        s.boughtYears().stream()
                                .map(y -> new WishBoughtYear(
                                        y.year(), y.count(), y.paidTotal().cents(), y.averageDays()))
                                .toList(),
                        s.droppedListTotal().cents())
                .plannedCategoryId(settings.plannedCategoryId());
    }

    private static generated.financeflow.api.model.WishlistSettings toApi(WishlistSettings s) {
        return new generated.financeflow.api.model.WishlistSettings(s.noticeDays(), s.longDays())
                .plannedCategoryId(s.plannedCategoryId());
    }

    private static Money money(Long cents) {
        return cents == null ? null : Money.ofCents(cents);
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** Blank optional text counts as absent. */
    private static String trimToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
