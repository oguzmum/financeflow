package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;

/**
 * The planned wishlist expense of the current month: the counted prices of all open wishes that aren't excluded
 * (WP-48). Computed on every read, nothing is stored per month; once the month is over it simply belongs to the next.
 *
 * @param categoryId the expense category it shows up under, {@code null} if none is chosen
 * @param month the current month
 * @param items the wishes that count, highest priority first, then oldest first
 */
public record PlannedWishlist(Long categoryId, YearMonth month, List<Item> items, Money total) {

    /** One wish in the planned line (drill-down). */
    public record Item(long id, String name, Money countedPrice) {}

    public PlannedWishlist {
        items = List.copyOf(items);
    }

    public static PlannedWishlist of(List<WishItem> wishes, Long categoryId, YearMonth month) {
        List<Item> items = wishes.stream()
                .filter(WishItem::countsAsPlanned)
                .sorted(Comparator.comparing((WishItem w) -> w.content().priority())
                        .thenComparing(w -> w.content().addedOn())
                        .thenComparing(WishItem::id))
                .map(w -> new Item(w.id(), w.content().name(), w.countedPrice()))
                .toList();
        return new PlannedWishlist(
                categoryId,
                month,
                items,
                Money.sum(items.stream().map(Item::countedPrice).toList()));
    }

    /** The line appears in the expenses view only with a category and a positive sum. */
    public boolean shows() {
        return categoryId != null && total.isPositive();
    }
}
