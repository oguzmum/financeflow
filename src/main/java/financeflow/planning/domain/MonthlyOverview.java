package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The monthly overview of one account (ADR-0009 §5), computed from the standing orders on every request; nothing of it
 * is stored.
 *
 * <ul>
 *   <li>{@code income}: income orders into the account; {@code costs}: expense orders from it; {@code transfers}:
 *       transfer orders from it to other accounts. {@code left} = income − costs − transfers.
 *   <li>Each item appears in the month it is actually due, with the amount valid on its due date. A yearly item shows
 *       up once, in its month.
 *   <li>Skipped occurrences are listed but count in no sum.
 *   <li>Recommendations are displayed only and never part of a sum.
 * </ul>
 */
public record MonthlyOverview(
        long accountId,
        YearMonth month,
        Section income,
        Section costs,
        Section transfers,
        Money left,
        List<Recommendation> recommendations,
        List<PlannedChange> plannedChanges,
        List<StandingOrder> errors) {

    /** @param total sum over the items that count (not skipped) */
    public record Section(List<Item> items, Money total) {}

    /**
     * @param nextAmountChange the next amount version after the due date, if any
     * @param recommendedAmount transfers only, if the target has a recommendation; display only
     */
    public record Item(
            StandingOrder order,
            Occurrence occurrence,
            Optional<AmountVersion> nextAmountChange,
            Optional<Money> recommendedAmount) {}

    /**
     * Recommended monthly transfer into {@code accountId} = Σ (amount × occurrences per year) / 12 over the expense
     * orders paid from it, with the amounts valid today.
     *
     * @param actualMonthly what the transfer orders from the overview's account into it move per month
     */
    public record Recommendation(
            long accountId,
            Money recommendedMonthly,
            Money actualMonthly,
            Money yearlyTotal,
            List<PaidFrom> paidFrom) {}

    /** @param nextDueDate after today, if any */
    public record PaidFrom(StandingOrder order, Money amount, Money yearlyAmount, Optional<LocalDate> nextDueDate) {}

    public record PlannedChange(StandingOrder order, AmountVersion version, Money previousAmount) {}

    /**
     * Computes the overview.
     *
     * @param orders all standing orders (the overview needs the orders of other accounts for the recommendations)
     * @param stored stored occurrences by order id, then due date
     * @param today "today" in Europe/Berlin
     */
    public static MonthlyOverview compute(
            long accountId,
            YearMonth month,
            LocalDate today,
            List<StandingOrder> orders,
            Map<Long, Map<LocalDate, StoredOccurrence>> stored) {
        List<StandingOrder> own =
                orders.stream().filter(o -> o.accountId() == accountId).toList();

        Map<Long, Recommendation> recommendations = recommendations(accountId, today, orders);

        Map<StandingOrderKind, List<Item>> byKind = new HashMap<>();
        for (StandingOrder order : own) {
            for (LocalDate dueDate : order.schedule().between(month.atDay(1), month.atEndOfMonth())) {
                Occurrence occurrence = Occurrence.of(order, dueDate, stored.getOrDefault(order.id(), Map.of()));
                Optional<Money> recommended = order.kind() == StandingOrderKind.TRANSFER
                        ? Optional.ofNullable(recommendations.get(order.toAccountId()))
                                .map(Recommendation::recommendedMonthly)
                        : Optional.empty();
                byKind.computeIfAbsent(order.kind(), k -> new ArrayList<>())
                        .add(new Item(order, occurrence, order.nextAmountChangeAfter(dueDate), recommended));
            }
        }
        Section income = section(byKind.get(StandingOrderKind.INCOME));
        Section costs = section(byKind.get(StandingOrderKind.EXPENSE));
        Section transfers = section(byKind.get(StandingOrderKind.TRANSFER));
        Money left = income.total().minus(costs.total()).minus(transfers.total());

        return new MonthlyOverview(
                accountId,
                month,
                income,
                costs,
                transfers,
                left,
                List.copyOf(recommendations.values()),
                plannedChanges(own, today),
                own.stream()
                        .filter(o -> o.bookingError() != null)
                        .sorted(BY_NAME)
                        .toList());
    }

    private static final Comparator<StandingOrder> BY_NAME =
            Comparator.comparing(StandingOrder::name, String.CASE_INSENSITIVE_ORDER);

    private static Section section(List<Item> items) {
        if (items == null) {
            return new Section(List.of(), Money.ZERO);
        }
        List<Item> sorted = items.stream()
                .sorted(Comparator.comparing((Item i) -> i.occurrence().dueDate())
                        .thenComparing(i -> i.order().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        Money total = Money.sum(sorted.stream()
                .map(Item::occurrence)
                .filter(Occurrence::counts)
                .map(Occurrence::amount)
                .toList());
        return new Section(sorted, total);
    }

    /**
     * One recommendation per account the overview's account transfers to (with an order not ended today) and that pays
     * at least one expense order not ended today. Ordered by the first transfer order's name.
     */
    private static Map<Long, Recommendation> recommendations(
            long accountId, LocalDate today, List<StandingOrder> orders) {
        Map<Long, List<StandingOrder>> transfersByTarget = new LinkedHashMap<>();
        orders.stream()
                .filter(o ->
                        o.kind() == StandingOrderKind.TRANSFER && o.accountId() == accountId && !o.isEndedOn(today))
                .sorted(BY_NAME)
                .forEach(o -> transfersByTarget
                        .computeIfAbsent(o.toAccountId(), k -> new ArrayList<>())
                        .add(o));

        Map<Long, Recommendation> result = new LinkedHashMap<>();
        transfersByTarget.forEach((target, transfers) -> {
            List<PaidFrom> paidFrom = orders.stream()
                    .filter(o ->
                            o.kind() == StandingOrderKind.EXPENSE && o.accountId() == target && !o.isEndedOn(today))
                    .sorted(BY_NAME)
                    .map(o -> {
                        Money amount = amountToday(o, today);
                        return new PaidFrom(
                                o,
                                amount,
                                times(amount, o.interval().perYear()),
                                o.schedule().nextAfter(today));
                    })
                    .toList();
            if (paidFrom.isEmpty()) {
                return;
            }
            Money yearly =
                    Money.sum(paidFrom.stream().map(PaidFrom::yearlyAmount).toList());
            Money actualYearly = Money.sum(transfers.stream()
                    .map(o -> times(amountToday(o, today), o.interval().perYear()))
                    .toList());
            result.put(target, new Recommendation(target, perMonth(yearly), perMonth(actualYearly), yearly, paidFrom));
        });
        return result;
    }

    private static List<PlannedChange> plannedChanges(List<StandingOrder> own, LocalDate today) {
        List<PlannedChange> changes = new ArrayList<>();
        for (StandingOrder order : own) {
            // The first version is the order's start, not a change
            for (AmountVersion version :
                    order.amounts().subList(1, order.amounts().size())) {
                boolean stillRuns =
                        order.endDate() == null || !version.validFrom().isAfter(order.endDate());
                if (version.validFrom().isAfter(today) && stillRuns) {
                    changes.add(new PlannedChange(
                            order, version, order.amountOn(version.validFrom().minusDays(1))));
                }
            }
        }
        changes.sort(Comparator.comparing((PlannedChange c) -> c.version().validFrom())
                .thenComparing(c -> c.order().name(), String.CASE_INSENSITIVE_ORDER));
        return changes;
    }

    /** "Valid today"; for an order that starts later, its first amount. */
    private static Money amountToday(StandingOrder order, LocalDate today) {
        return order.amountOn(today);
    }

    private static Money times(Money amount, int factor) {
        return Money.ofCents(Math.multiplyExact(amount.cents(), factor));
    }

    /** A yearly sum per month, rounded half up to the cent (sums are never negative here). */
    private static Money perMonth(Money yearly) {
        return Money.ofCents(Math.floorDiv(yearly.cents() + 6, 12));
    }
}
