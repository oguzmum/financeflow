package financeflow.planning.domain;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Figures above the wishlist (WP-48): counts per status, open totals by list price and by counted price, the planned
 * expense, list-price sums per priority, bought wishes per year and what dropping saved.
 *
 * @param openListTotal open wishes by list price
 * @param openCountedTotal open wishes by counted price (expected price if set)
 * @param plannedExpense open, not excluded, by counted price (what the expenses view adds)
 * @param perPriority open wishes by list price, for each priority (zero included)
 * @param boughtYears newest year first
 * @param droppedListTotal dropped wishes by list price: "nicht ausgegeben"
 */
public record WishlistSummary(
        int openCount,
        int boughtCount,
        int droppedCount,
        Money openListTotal,
        Money openCountedTotal,
        Money plannedExpense,
        Map<Priority, Money> perPriority,
        List<BoughtYear> boughtYears,
        Money droppedListTotal) {

    /** Bought wishes of one year (by purchase date). {@code averageDays}: days on the list, rounded half up. */
    public record BoughtYear(int year, int count, Money paidTotal, long averageDays) {}

    public static WishlistSummary of(List<WishItem> wishes, LocalDate today) {
        List<WishItem> open = byStatus(wishes, WishStatus.OPEN);
        List<WishItem> bought = byStatus(wishes, WishStatus.BOUGHT);
        List<WishItem> dropped = byStatus(wishes, WishStatus.DROPPED);

        Map<Priority, Money> perPriority = new EnumMap<>(Priority.class);
        for (Priority priority : Priority.values()) {
            perPriority.put(
                    priority,
                    listTotal(open.stream()
                            .filter(w -> w.content().priority() == priority)
                            .toList()));
        }

        Map<Integer, List<WishItem>> byYear = new TreeMap<>(Comparator.reverseOrder());
        bought.forEach(w -> byYear.computeIfAbsent(w.closedOn().getYear(), y -> new ArrayList<>())
                .add(w));
        List<BoughtYear> years = byYear.entrySet().stream()
                .map(e -> {
                    List<WishItem> items = e.getValue();
                    long days = items.stream().mapToLong(w -> w.ageDays(today)).sum();
                    return new BoughtYear(
                            e.getKey(),
                            items.size(),
                            Money.sum(items.stream().map(WishItem::paidPrice).toList()),
                            BigDecimal.valueOf(days)
                                    .divide(BigDecimal.valueOf(items.size()), 0, RoundingMode.HALF_UP)
                                    .longValueExact());
                })
                .toList();

        return new WishlistSummary(
                open.size(),
                bought.size(),
                dropped.size(),
                listTotal(open),
                Money.sum(open.stream().map(WishItem::countedPrice).toList()),
                Money.sum(open.stream()
                        .filter(WishItem::countsAsPlanned)
                        .map(WishItem::countedPrice)
                        .toList()),
                perPriority,
                years,
                listTotal(dropped));
    }

    private static List<WishItem> byStatus(List<WishItem> wishes, WishStatus status) {
        return wishes.stream().filter(w -> w.status() == status).toList();
    }

    private static Money listTotal(List<WishItem> wishes) {
        return Money.sum(wishes.stream().map(w -> w.content().price()).toList());
    }
}
