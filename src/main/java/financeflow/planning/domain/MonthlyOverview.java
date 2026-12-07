package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 *   <li>Financing payments (WP-42, ADR-0010 §2) of the account count under {@code costs}, in the month they are due.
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

    /**
     * @param financings financing payments (costs only; empty in the other sections)
     * @param total sum over the items and financing payments that count (not skipped)
     */
    public record Section(List<Item> items, List<FinancingItem> financings, Money total) {}

    /** One payment of a financing paid from the account (ADR-0010 §2: rates appear under "Kosten"). */
    public record FinancingItem(Financing financing, FinancingSchedule.Row row) {}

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
     * Recommended monthly transfer into the annual-costs account {@code accountId} (WP-55) = Σ (amount × occurrences per
     * year) / 12 over the expense orders not ended today with an interval other than monthly, on any account, with the
     * amounts valid today.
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
        return compute(accountId, month, today, orders, stored, List.of(), null);
    }

    /**
     * Computes the overview including financing payments and the recommendation.
     *
     * @param financingPayments payments of all financings; those of other accounts or months are ignored
     * @param annualCostsAccountId the account marked for the yearly costs (WP-55), {@code null} if none: then there is
     *     no recommendation
     */
    public static MonthlyOverview compute(
            long accountId,
            YearMonth month,
            LocalDate today,
            List<StandingOrder> orders,
            Map<Long, Map<LocalDate, StoredOccurrence>> stored,
            List<FinancingItem> financingPayments,
            Long annualCostsAccountId) {
        List<StandingOrder> own =
                orders.stream().filter(o -> o.accountId() == accountId).toList();

        Map<Long, Recommendation> recommendations = annualCostsAccountId == null
                ? Map.of()
                : recommendation(accountId, annualCostsAccountId, today, orders);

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
        List<FinancingItem> financings = financingPayments.stream()
                .filter(p -> p.financing().accountId() == accountId)
                .filter(p -> YearMonth.from(p.row().dueDate()).equals(month))
                .sorted(Comparator.comparing((FinancingItem p) -> p.row().dueDate())
                        .thenComparing(p -> p.financing().name(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        Section income = section(byKind.get(StandingOrderKind.INCOME), List.of());
        Section costs = section(byKind.get(StandingOrderKind.EXPENSE), financings);
        Section transfers = section(byKind.get(StandingOrderKind.TRANSFER), List.of());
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

    private static Section section(List<Item> items, List<FinancingItem> financings) {
        Money financed = Money.sum(financings.stream()
                .filter(p -> p.row().counts())
                .map(p -> p.row().payment())
                .toList());
        if (items == null) {
            return new Section(List.of(), financings, financed);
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
        return new Section(sorted, financings, total.plus(financed));
    }

    /**
     * The recommendation for the annual-costs account (WP-55), keyed by its id: only if the overview's account transfers
     * to it (with an order not ended today) and at least one expense order not ended today runs less often than
     * monthly, on any account. Every other transfer target gets none.
     */
    private static Map<Long, Recommendation> recommendation(
            long accountId, long target, LocalDate today, List<StandingOrder> orders) {
        List<StandingOrder> transfers = orders.stream()
                .filter(o -> o.kind() == StandingOrderKind.TRANSFER
                        && o.accountId() == accountId
                        && Long.valueOf(target).equals(o.toAccountId())
                        && !o.isEndedOn(today))
                .toList();
        List<PaidFrom> paidFrom = orders.stream()
                .filter(o -> o.kind() == StandingOrderKind.EXPENSE
                        && o.interval() != Interval.MONTHLY
                        && !o.isEndedOn(today))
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
        if (transfers.isEmpty() || paidFrom.isEmpty()) {
            return Map.of();
        }
        Money yearly = Money.sum(paidFrom.stream().map(PaidFrom::yearlyAmount).toList());
        Money actualYearly = Money.sum(transfers.stream()
                .map(o -> times(amountToday(o, today), o.interval().perYear()))
                .toList());
        return Map.of(target, new Recommendation(target, perMonth(yearly), perMonth(actualYearly), yearly, paidFrom));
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
