package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The default monthly savings rate of the savings plan (WP-46): the sum of the amounts valid today (ADR-0009 §1) of
 * all monthly transfer orders into a depot that haven't ended. Transfer orders into a depot with another interval
 * don't fit a monthly rate; they are only counted, so the page can say they were left out.
 *
 * @param amount empty if there is no monthly transfer order into a depot
 * @param sources the orders summed up, by name
 * @param ignoredNonMonthly quarterly, half-yearly and yearly transfer orders into a depot
 */
public record SavingsRate(Optional<Money> amount, List<Source> sources, int ignoredNonMonthly) {

    public record Source(StandingOrder order, Money amount) {}

    /**
     * @param depotIds the open private brokerage accounts
     * @param today "today" in Europe/Berlin
     */
    public static SavingsRate from(List<StandingOrder> orders, Set<Long> depotIds, LocalDate today) {
        List<Source> sources = new ArrayList<>();
        int ignored = 0;
        for (StandingOrder order : orders) {
            boolean intoDepot = order.kind() == StandingOrderKind.TRANSFER
                    && depotIds.contains(order.toAccountId())
                    && !order.isEndedOn(today);
            if (!intoDepot) {
                continue;
            }
            if (order.interval() == Interval.MONTHLY) {
                sources.add(new Source(order, order.amountOn(today)));
            } else {
                ignored++;
            }
        }
        sources.sort(Comparator.comparing((Source s) -> s.order().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(s -> s.order().id()));
        Optional<Money> amount = sources.isEmpty()
                ? Optional.empty()
                : Optional.of(Money.sum(sources.stream().map(Source::amount).toList()));
        return new SavingsRate(amount, List.copyOf(sources), ignored);
    }
}
