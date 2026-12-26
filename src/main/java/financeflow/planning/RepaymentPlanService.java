package financeflow.planning;

import static financeflow.planning.domain.FinancingRuleViolation.Rule.FINANCING_INVALID;

import financeflow.ledger.AccountService;
import financeflow.ledger.LedgerQueries;
import financeflow.ledger.domain.AccountDetails;
import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.planning.domain.Financing;
import financeflow.planning.domain.FinancingExtraPayment;
import financeflow.planning.domain.FinancingRuleViolation;
import financeflow.planning.domain.FinancingSchedule;
import financeflow.planning.domain.Interval;
import financeflow.planning.domain.Occurrence;
import financeflow.planning.domain.OccurrenceStatus;
import financeflow.planning.domain.Projection;
import financeflow.planning.domain.ProjectionRepository;
import financeflow.planning.domain.RepaymentPlan;
import financeflow.planning.domain.RepaymentPlanRepository;
import financeflow.planning.domain.RepaymentScenarios;
import financeflow.planning.domain.RepaymentSettings;
import financeflow.planning.domain.StandingOrder;
import financeflow.planning.domain.StandingOrderKind;
import financeflow.portfolio.PortfolioService;
import financeflow.portfolio.domain.MarketValue;
import financeflow.portfolio.domain.MarketValues;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the repayment plans (WP-57, ADR-0015): the assumptions, the scenarios computed from what the app already
 * knows, and one stored plan per financing whose extra payments follow it.
 */
@Service
public class RepaymentPlanService {

    private final RepaymentPlanRepository repository;
    private final FinancingService financings;
    private final StandingOrderService standingOrders;
    private final ProjectionRepository bookings;
    private final LedgerQueries ledger;
    private final AccountService accounts;
    private final PortfolioService portfolio;
    private final PlanningClock clock;

    RepaymentPlanService(
            RepaymentPlanRepository repository,
            FinancingService financings,
            StandingOrderService standingOrders,
            ProjectionRepository bookings,
            LedgerQueries ledger,
            AccountService accounts,
            PortfolioService portfolio,
            PlanningClock clock) {
        this.repository = repository;
        this.financings = financings;
        this.standingOrders = standingOrders;
        this.bookings = bookings;
        this.ledger = ledger;
        this.accounts = accounts;
        this.portfolio = portfolio;
        this.clock = clock;
    }

    /**
     * What the standing orders suggest for assumptions that were never saved; {@code null} where they say nothing.
     *
     * @param sourceAccountId the most valuable depot, where a one-off extra payment could come from
     * @param spendingAccountId target of the largest monthly transfer into a current account or cash
     */
    public record Suggestion(
            Long mainAccountId,
            Money monthlyAmount,
            Long reserveAccountId,
            Long depotAccountId,
            Long sourceAccountId,
            Long spendingAccountId) {}

    /**
     * The scenarios with today's monthly transfers, to compare against.
     *
     * @param accountIds the accounts behind {@link RepaymentScenarios.Point#balances()}, in that order
     */
    public record Comparison(RepaymentScenarios scenarios, Map<Long, Money> transfersToday, List<Long> accountIds) {}

    @Transactional(readOnly = true)
    public Optional<RepaymentSettings> settings() {
        return repository.settings();
    }

    @Transactional
    public void saveSettings(RepaymentSettings settings) {
        check(settings, openPrivate());
        repository.saveSettings(settings);
    }

    @Transactional(readOnly = true)
    public Suggestion suggestion() {
        LocalDate today = clock.today();
        Map<Long, AccountDetails> open = openPrivate();
        List<StandingOrder> transfers = monthlyTransfers(open, today);
        Optional<StandingOrder> reserve = transfers.stream()
                .filter(o -> open.get(o.toAccountId()).kind() == AccountKind.SAVINGS)
                .filter(o -> !open.get(o.toAccountId()).annualCostsReserve())
                .max(Comparator.comparing(o -> o.amountOn(today)));
        Optional<StandingOrder> depot = transfers.stream()
                .filter(o -> open.get(o.toAccountId()).kind() == AccountKind.BROKERAGE)
                .max(Comparator.comparing(o -> o.amountOn(today)));
        Optional<StandingOrder> spending = transfers.stream()
                .filter(o -> open.get(o.toAccountId()).kind() == AccountKind.CHECKING
                        || open.get(o.toAccountId()).kind() == AccountKind.CASH)
                .max(Comparator.comparing(o -> o.amountOn(today)));
        List<Long> depots = open.values().stream()
                .filter(a -> a.kind() == AccountKind.BROKERAGE)
                .map(AccountDetails::id)
                .toList();
        MarketValues values = portfolio.marketValues(depots, List.of(today));
        Long source = depots.stream()
                .max(Comparator.comparing(id -> values.at(id, today).value()))
                .orElse(null);
        return new Suggestion(
                reserve.or(() -> depot).map(StandingOrder::accountId).orElse(null),
                reserve.map(o -> o.amountOn(today)).orElse(null),
                reserve.map(StandingOrder::toAccountId).orElse(null),
                depot.map(StandingOrder::toAccountId).orElse(source),
                source,
                spending.map(StandingOrder::toAccountId).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<RepaymentPlan> list() {
        return repository.findAll();
    }

    /** The scenarios for a financing (ADR-0015 §2); nothing is saved. */
    @Transactional(readOnly = true)
    public Comparison compare(long financingId, RepaymentSettings settings, RepaymentPlan.Choice choice) {
        LocalDate today = clock.today();
        Map<Long, AccountDetails> open = openPrivate();
        check(settings, open);
        if (choice.sourceAccountId() != null) {
            requireOpen(open, choice.sourceAccountId());
        }
        Financing financing = financings.get(financingId).financing().withoutPlanAfter(today);
        requireOpen(open, financing.accountId());
        checkOnceDate(financingId, choice, today);

        FinancingSchedule base = financing.schedule(financings.storedPayments(financingId));
        // with a balloon payment the comparison may run on until a new loan for it is paid off
        LocalDate end = YearMonth.from(base.payoffDate() == null ? today : base.payoffDate())
                .plusMonths(base.balloon().isPresent() ? settings.loanMonths() : 0)
                .atEndOfMonth();
        List<FinancingService.Planned> others = financings.list().stream()
                .filter(p -> p.financing().id() != financingId
                        && open.containsKey(p.financing().accountId()))
                .toList();

        List<Projection.Movement> movements = new ArrayList<>();
        bookings.bookingsAfter(today).stream()
                .filter(m -> !m.date().isAfter(end))
                .forEach(movements::add);
        List<RepaymentScenarios.Transfer> transfers = new ArrayList<>();
        Map<Long, StandingOrder> orders =
                standingOrders.list(null).stream().collect(Collectors.toMap(StandingOrder::id, Function.identity()));
        for (Occurrence occurrence : standingOrders.occurrences(Projection.start(today), end)) {
            if (occurrence.status() != OccurrenceStatus.PLANNED) {
                continue;
            }
            StandingOrder order = orders.get(occurrence.standingOrderId());
            boolean regular = isMonthlyTransferFrom(settings.mainAccountId(), order);
            YearMonth month = YearMonth.from(occurrence.dueDate());
            if (regular && isReplaced(settings, order) && month.isAfter(YearMonth.from(today))) {
                continue; // the monthly amount takes its place
            }
            movements.addAll(ProjectionService.effects(order, occurrence));
            if (regular) {
                transfers.add(new RepaymentScenarios.Transfer(order.toAccountId(), month, occurrence.amount()));
            }
        }
        for (FinancingService.Planned other : others) {
            for (FinancingSchedule.Row row : other.schedule().between(Projection.start(today), end)) {
                if (row.counts()) {
                    movements.add(new Projection.Movement(
                            "financing:" + other.financing().id() + ":" + row.dueDate() + ":" + row.kind(),
                            row.dueDate(),
                            other.financing().accountId(),
                            row.payment().negate()));
                }
            }
        }

        List<RepaymentScenarios.Account> balances = balances(open.values(), today);
        RepaymentScenarios scenarios = RepaymentScenarios.compute(
                new RepaymentScenarios.Situation(
                        today,
                        balances,
                        movements,
                        transfers,
                        oneOffs(others, today),
                        date -> Money.sum(others.stream()
                                .map(p -> p.schedule().remainingOn(date))
                                .toList()),
                        financing,
                        financings.storedPayments(financingId)),
                settings,
                choice);
        return new Comparison(
                scenarios,
                transfersToday(settings, orders.values(), today),
                balances.stream().map(RepaymentScenarios.Account::id).toList());
    }

    /** Saves the plan and writes its future extra payments (ADR-0015 §3), replacing an earlier one. */
    @Transactional
    public void save(RepaymentPlan plan, RepaymentSettings settings) {
        RepaymentScenarios.Result result =
                compare(plan.financingId(), settings, plan.choice()).scenarios().results().stream()
                        .filter(r -> r.scenario() == plan.scenario())
                        .findFirst()
                        .orElseThrow(() -> new FinancingRuleViolation(
                                FINANCING_INVALID, "Dieses Szenario gibt es für die Finanzierung nicht."));
        saveSettings(settings);
        repository.save(plan);
        financings.replacePlannedExtraPayments(
                plan.financingId(),
                result.extraPayments().stream()
                        .map(e -> new FinancingExtraPayment(e.date(), e.amount(), true))
                        .toList());
    }

    /** Deletes the plan and its future extra payments. Repeating it is a no-op. */
    @Transactional
    public void delete(long financingId) {
        financings.releasePlannedExtraPayments(financingId);
        repository.delete(financingId);
    }

    // --- rules -------------------------------------------------------------------------------------------------------

    /** A date up to today is fine only for a stored plan whose one-off has happened by now. */
    private void checkOnceDate(long financingId, RepaymentPlan.Choice choice, LocalDate today) {
        if (choice.onceDate() == null || choice.onceDate().isAfter(today)) {
            return;
        }
        boolean happened = repository
                .find(financingId)
                .map(RepaymentPlan::choice)
                .filter(c -> choice.onceDate().equals(c.onceDate())
                        && choice.onceAmount().equals(c.onceAmount()))
                .isPresent();
        if (!happened) {
            throw invalid("Eine Sondertilgung lässt sich nur für die Zukunft planen.");
        }
    }

    private static void check(RepaymentSettings settings, Map<Long, AccountDetails> open) {
        requireOpen(open, settings.mainAccountId());
        requireOpen(open, settings.reserveAccountId());
        requireOpen(open, settings.savingsAccountId());
        requireOpen(open, settings.depotAccountId());
        if (settings.firstAccountId() != null) {
            requireOpen(open, settings.firstAccountId());
        }
        if (settings.spendingAccountId() != null) {
            requireOpen(open, settings.spendingAccountId());
            if (open.get(settings.spendingAccountId()).kind() == AccountKind.BROKERAGE) {
                throw invalid("Ein Depot kann nicht das Konto zum Ausgeben sein.");
            }
        }
        if (open.get(settings.depotAccountId()).kind() != AccountKind.BROKERAGE) {
            throw invalid("„" + open.get(settings.depotAccountId()).name() + "“ ist kein Depot.");
        }
        for (long id : List.of(settings.mainAccountId(), settings.reserveAccountId(), settings.savingsAccountId())) {
            if (open.get(id).kind() == AccountKind.BROKERAGE) {
                throw invalid("„" + open.get(id).name() + "“ ist ein Depot. Bitte ein anderes Konto wählen.");
            }
        }
    }

    private static void requireOpen(Map<Long, AccountDetails> open, long id) {
        if (!open.containsKey(id)) {
            throw invalid("Ein gewähltes Konto ist geschlossen, geschäftlich oder gibt es nicht. Bitte neu wählen.");
        }
    }

    private static FinancingRuleViolation invalid(String message) {
        return new FinancingRuleViolation(FINANCING_INVALID, message);
    }

    // --- what the app knows ------------------------------------------------------------------------------------------

    private Map<Long, AccountDetails> openPrivate() {
        return accounts.list().stream()
                .filter(a -> !a.isClosed() && a.scope() == AccountScope.PRIVATE)
                .collect(Collectors.toMap(AccountDetails::id, Function.identity(), (a, b) -> a, TreeMap::new));
    }

    private List<RepaymentScenarios.Account> balances(Collection<AccountDetails> open, LocalDate today) {
        Map<Long, Money> booked = ledger.balances(today);
        MarketValues values = portfolio.marketValues(
                open.stream()
                        .filter(a -> a.kind() == AccountKind.BROKERAGE)
                        .map(AccountDetails::id)
                        .toList(),
                List.of(today));
        return open.stream()
                .map(a -> {
                    Money balance = booked.getOrDefault(a.id(), Money.ZERO);
                    if (a.kind() != AccountKind.BROKERAGE) {
                        return new RepaymentScenarios.Account(a.id(), a.kind(), balance, balance);
                    }
                    MarketValue value = values.at(a.id(), today);
                    return new RepaymentScenarios.Account(a.id(), a.kind(), value.value(), value.booked());
                })
                .toList();
    }

    private List<StandingOrder> monthlyTransfers(Map<Long, AccountDetails> open, LocalDate today) {
        return standingOrders.list(null).stream()
                .filter(o -> o.kind() == StandingOrderKind.TRANSFER && o.interval() == Interval.MONTHLY)
                .filter(o -> !o.isEndedOn(today))
                .filter(o -> open.containsKey(o.accountId()) && open.containsKey(o.toAccountId()))
                .filter(o -> open.get(o.accountId()).kind() != AccountKind.BROKERAGE)
                .toList();
    }

    private static List<RepaymentScenarios.OneOff> oneOffs(List<FinancingService.Planned> others, LocalDate today) {
        return others.stream()
                .filter(p -> p.financing().isOneOff())
                .flatMap(p -> p.schedule().rows().stream()
                        .filter(r -> r.balloon() && r.counts() && r.dueDate().isAfter(today))
                        .map(r -> new RepaymentScenarios.OneOff(
                                p.financing().id(),
                                p.financing().name(),
                                r.dueDate(),
                                r.payment(),
                                p.financing().accountId())))
                .sorted(Comparator.comparing(RepaymentScenarios.OneOff::dueDate))
                .toList();
    }

    private static Map<Long, Money> transfersToday(
            RepaymentSettings settings, Collection<StandingOrder> orders, LocalDate today) {
        Map<Long, Money> result = new TreeMap<>();
        orders.stream()
                .filter(o -> isMonthlyTransferFrom(settings.mainAccountId(), o) && !o.isEndedOn(today))
                .forEach(o -> result.merge(o.toAccountId(), o.amountOn(today), Money::plus));
        return result;
    }

    private static boolean isMonthlyTransferFrom(long mainAccountId, StandingOrder order) {
        return order.kind() == StandingOrderKind.TRANSFER
                && order.interval() == Interval.MONTHLY
                && order.accountId() == mainAccountId;
    }

    private static boolean isReplaced(RepaymentSettings settings, StandingOrder order) {
        return Objects.equals(order.toAccountId(), settings.reserveAccountId())
                || Objects.equals(order.toAccountId(), settings.savingsAccountId());
    }
}
