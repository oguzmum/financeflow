package financeflow.planning;

import financeflow.ledger.AccountService;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountScope;
import financeflow.planning.domain.FinancingRuleViolation;
import financeflow.planning.domain.FinancingSchedule;
import financeflow.planning.domain.Occurrence;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.Projection;
import financeflow.planning.domain.ProjectionGroup;
import financeflow.planning.domain.ProjectionReport;
import financeflow.planning.domain.ProjectionRepository;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderKind;
import financeflow.planning.domain.UnbookedOccurrence;
import financeflow.planning.domain.VariableSpending;
import financeflow.portfolio.PortfolioService;
import financeflow.portfolio.domain.MarketValue;
import financeflow.portfolio.domain.MarketValues;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The balance projection (FR-PRJ-1, WP-41): today's balance from the ledger (a depot with a valuation starts from its
 * market value today, WP-49, still without price development), plus bookings already captured with a later date, plus
 * the upcoming occurrences of the standing orders ({@link StandingOrderService#occurrences}, the shared base with the
 * overview, ADR-0009 §6), plus the open financing payments in the month they are due (WP-42, ADR-0010 §4), plus the
 * variable spending (Ø). Read only, computed on every request. The remaining debt of a financing is never subtracted:
 * only its payments count.
 *
 * <p>With a repayment plan in force (WP-59, ADR-0015 §4) its transfers take the place of the standing orders they
 * replace, and its living costs that of the main account's variable spending, so both show the same.
 */
@Service
public class ProjectionService {

    private final StandingOrderService standingOrders;
    private final FinancingService financings;
    private final RepaymentPlanService repaymentPlans;
    private final ProjectionRepository bookings;
    private final LedgerQueries ledger;
    private final AccountService accounts;
    private final PortfolioService portfolio;
    private final PlanningClock clock;

    ProjectionService(
            StandingOrderService standingOrders,
            FinancingService financings,
            RepaymentPlanService repaymentPlans,
            ProjectionRepository bookings,
            LedgerQueries ledger,
            AccountService accounts,
            PortfolioService portfolio,
            PlanningClock clock) {
        this.standingOrders = standingOrders;
        this.financings = financings;
        this.repaymentPlans = repaymentPlans;
        this.bookings = bookings;
        this.ledger = ledger;
        this.accounts = accounts;
        this.portfolio = portfolio;
        this.clock = clock;
    }

    /**
     * The projection of one open account, main or sub-account alike (no group sum).
     *
     * @throws InvalidProjectionRequest for an unknown or closed account or an invalid horizon
     */
    @Transactional(readOnly = true)
    public ProjectionReport forAccount(long accountId, int months, boolean variable) {
        checkHorizon(months);
        AccountDetails account = accounts.list().stream()
                .filter(a -> a.id() == accountId)
                .findFirst()
                .orElseThrow(() -> new InvalidProjectionRequest("Das Konto " + accountId + " gibt es nicht."));
        if (account.isClosed()) {
            throw new InvalidProjectionRequest(
                    "Das Konto „" + account.name() + "“ ist geschlossen. Eine Prognose gibt es nur für offene Konten.");
        }
        return project(null, List.of(account), months, variable);
    }

    /**
     * The projection of a sum of the open accounts of one scope (ADR-0003: private and business never mixed).
     *
     * @throws InvalidProjectionRequest for an invalid horizon
     */
    @Transactional(readOnly = true)
    public ProjectionReport forGroup(ProjectionGroup group, AccountScope scope, int months, boolean variable) {
        checkHorizon(months);
        List<AccountDetails> included = accounts.list().stream()
                .filter(a -> !a.isClosed() && a.scope() == scope && group.includes(a.kind()))
                .toList();
        return project(group, included, months, variable);
    }

    private ProjectionReport project(
            ProjectionGroup group, List<AccountDetails> included, int months, boolean variableIncluded) {
        LocalDate today = clock.today();
        LocalDate end = Projection.horizonEnd(today, months);
        Set<Long> ids = included.stream().map(AccountDetails::id).collect(Collectors.toSet());
        Map<Long, Money> balances = new HashMap<>(ledger.balances(today));
        LocalDate marketValueAsOf = startAtMarketValue(included, balances, today);
        Map<Long, StandingOrder> orders =
                standingOrders.list(null).stream().collect(Collectors.toMap(StandingOrder::id, Function.identity()));

        List<Projection.Movement> movements = new ArrayList<>();
        int futureBookings = 0;
        Set<String> seenBookings = new HashSet<>();
        for (Projection.Movement movement : bookings.bookingsAfter(today)) {
            if (movement.date().isAfter(end)) {
                continue;
            }
            movements.add(movement);
            if (ids.contains(movement.accountId()) && seenBookings.add(movement.source())) {
                futureBookings++;
            }
        }

        RepaymentPlanService.Active plan = null;
        boolean planFailed = false;
        if (included.stream().anyMatch(a -> a.scope() == AccountScope.PRIVATE)) {
            try {
                plan = repaymentPlans.active(end).orElse(null);
            } catch (FinancingRuleViolation e) {
                planFailed = true; // the page says so and shows the standing orders as they are
            }
        }
        if (plan != null) {
            movements.addAll(plan.movements());
        }

        Set<Long> countedOrders = new HashSet<>();
        for (Occurrence occurrence : standingOrders.occurrences(Projection.start(today), end)) {
            // Skipped ones and those with an occurrence row (booked) don't count; only open due dates do
            if (occurrence.status() != OccurrenceStatus.PLANNED) {
                continue;
            }
            StandingOrder order = orders.get(occurrence.standingOrderId());
            List<Projection.Movement> effects = effects(order, occurrence);
            if (plan != null && effects.stream().anyMatch(replacedBy(plan))) {
                continue;
            }
            movements.addAll(effects);
            if (effects.stream().anyMatch(m -> ids.contains(m.accountId()))) {
                countedOrders.add(order.id());
            }
        }

        // Financing payments (ADR-0010 §4): open ones count as outflows when due; assumed terms flag their month
        Set<YearMonth> assumedMonths = new TreeSet<>();
        for (FinancingService.Payment payment : financings.payments(Projection.start(today), end)) {
            FinancingSchedule.Row row = payment.row();
            if (row.status() != OccurrenceStatus.PLANNED) {
                continue;
            }
            long accountId = payment.financing().accountId();
            movements.add(new Projection.Movement(
                    "financing:" + payment.financing().id() + ":" + row.dueDate() + ":" + row.kind(),
                    row.dueDate(),
                    accountId,
                    row.payment().negate()));
            if (row.assumed() && ids.contains(accountId)) {
                assumedMonths.add(YearMonth.from(row.dueDate()));
            }
        }

        List<VariableSpending> variable = variable(included, today, plan);
        if (variableIncluded) {
            variable.forEach(v -> movements.addAll(v.spread(today, end)));
        }

        Map<Long, Projection.Result> perAccount = new LinkedHashMap<>();
        Projection.Result liquid = null;
        Projection.Result brokerage = null;
        if (group != null) {
            for (AccountDetails account : included) {
                perAccount.put(
                        account.id(), Projection.compute(today, months, List.of(account.id()), balances, movements));
            }
            if (group == ProjectionGroup.TOTAL) {
                liquid =
                        Projection.compute(today, months, idsOf(included, ProjectionGroup.LIQUID), balances, movements);
                brokerage = Projection.compute(
                        today, months, idsOf(included, ProjectionGroup.BROKERAGE), balances, movements);
            }
        }

        return new ProjectionReport(
                group,
                included,
                months,
                end,
                Projection.compute(today, months, ids, balances, movements),
                perAccount,
                liquid,
                brokerage,
                variable,
                variableIncluded,
                unbooked(orders.values(), ids, today),
                countedOrders.size(),
                futureBookings,
                marketValueAsOf,
                assumedMonths,
                plan == null ? null : plan.plan(),
                plan == null ? null : plan.settings().mainAccountId(),
                planFailed);
    }

    /**
     * Replaces the booked balance of each included depot with a valuation by its market value today (WP-49, ADR-0011
     * §2), so the projection starts from it; flows stay the same.
     *
     * @return the oldest valuation date used, {@code null} if no included depot has a valuation
     */
    private LocalDate startAtMarketValue(List<AccountDetails> included, Map<Long, Money> balances, LocalDate today) {
        List<Long> depots = included.stream()
                .filter(a -> a.kind() == financeflow.ledger.domain.AccountKind.BROKERAGE)
                .map(AccountDetails::id)
                .toList();
        if (depots.isEmpty()) {
            return null;
        }
        MarketValues values = portfolio.marketValues(depots, List.of(today));
        LocalDate oldest = null;
        for (long depot : depots) {
            MarketValue value = values.at(depot, today);
            if (value.fromValuation()) {
                balances.put(depot, value.value());
                oldest = oldest == null || value.asOf().isBefore(oldest) ? value.asOf() : oldest;
            }
        }
        return oldest;
    }

    /** What one occurrence does to the balances: income raises, expense lowers, a transfer moves (ADR-0002). */
    static List<Projection.Movement> effects(StandingOrder order, Occurrence occurrence) {
        String source = "order:" + order.id() + ":" + occurrence.dueDate();
        LocalDate date = occurrence.dueDate();
        Money amount = occurrence.amount();
        return switch (order.kind()) {
            case INCOME -> List.of(new Projection.Movement(source, date, order.accountId(), amount));
            case EXPENSE -> List.of(new Projection.Movement(source, date, order.accountId(), amount.negate()));
            case TRANSFER ->
                List.of(
                        new Projection.Movement(source, date, order.accountId(), amount.negate()),
                        new Projection.Movement(source, date, order.toAccountId(), amount));
        };
    }

    private static Predicate<Projection.Movement> replacedBy(RepaymentPlanService.Active plan) {
        return movement -> plan.replacedOrders().contains(movement.source());
    }

    private List<VariableSpending> variable(
            List<AccountDetails> included, LocalDate today, RepaymentPlanService.Active plan) {
        Map<Long, Money> net =
                bookings.variableNet(VariableSpending.windowStart(today), VariableSpending.windowEnd(today));
        Map<Long, LocalDate> firstBookings = bookings.firstBookingDates();
        return included.stream()
                .map(a -> VariableSpending.of(
                        a.id(), net.getOrDefault(a.id(), Money.ZERO), firstBookings.get(a.id()), today))
                .map(v -> plan == null ? v : withPlan(v, included, plan))
                .toList();
    }

    /** The plan knows better: the living costs of its main account and the interest of savings accounts. */
    private static VariableSpending withPlan(
            VariableSpending average, List<AccountDetails> included, RepaymentPlanService.Active plan) {
        if (average.accountId() == plan.settings().mainAccountId()) {
            return average.withMonthly(plan.settings().livingCosts().negate());
        }
        boolean savings = included.stream()
                .anyMatch(a -> a.id() == average.accountId()
                        && a.kind() == financeflow.ledger.domain.AccountKind.SAVINGS
                        && a.scope() == AccountScope.PRIVATE);
        return savings ? average.withMonthly(Money.ZERO) : average;
    }

    /**
     * Due dates up to today of the orders on the included accounts that the generator should have booked but didn't
     * (ADR-0009 §3): not counted, shown as a warning.
     */
    private List<UnbookedOccurrence> unbooked(Collection<StandingOrder> orders, Set<Long> ids, LocalDate today) {
        LocalDate from = orders.stream()
                .filter(o -> touches(o, ids))
                .map(StandingOrder::bookFrom)
                .min(Comparator.naturalOrder())
                .orElse(null);
        if (from == null || from.isAfter(today)) {
            return List.of();
        }
        Map<Long, StandingOrder> byId =
                orders.stream().collect(Collectors.toMap(StandingOrder::id, Function.identity()));
        return standingOrders.occurrences(from, today).stream()
                .filter(o -> o.status() == OccurrenceStatus.PLANNED)
                .map(o -> new UnbookedOccurrence(byId.get(o.standingOrderId()), o.dueDate(), o.amount()))
                .filter(u -> touches(u.order(), ids))
                .toList();
    }

    private static boolean touches(StandingOrder order, Set<Long> ids) {
        return ids.contains(order.accountId())
                || (order.kind() == StandingOrderKind.TRANSFER && ids.contains(order.toAccountId()));
    }

    private static List<Long> idsOf(List<AccountDetails> accounts, ProjectionGroup group) {
        return accounts.stream()
                .filter(a -> group.includes(a.kind()))
                .map(AccountDetails::id)
                .toList();
    }

    private static void checkHorizon(int months) {
        if (!Projection.HORIZONS.contains(months)) {
            throw new InvalidProjectionRequest("Der Zeitraum muss 6, 12, 24 oder 60 Monate lang sein.");
        }
    }
}
