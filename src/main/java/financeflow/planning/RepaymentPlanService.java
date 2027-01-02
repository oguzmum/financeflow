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
import financeflow.planning.domain.PaymentKind;
import financeflow.planning.domain.Projection;
import financeflow.planning.domain.ProjectionRepository;
import financeflow.planning.domain.RepaymentFunding;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use cases of the repayment plans (WP-57, ADR-0015): the assumptions, the scenarios computed from what the app already
 * knows, and the plan over all financings. Each financing has at most one chosen scenario; its extra payments follow it.
 * {@link #active} is the one calculation that every other page shows (ADR-0015 §4).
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

    /**
     * The plan in force.
     *
     * @param plan the chosen scenario of the financing that leads: the one with a balloon payment, else the longest
     * @param result of that scenario, with all other financings in it
     * @param replacedOrders sources ({@link Projection.Movement#source()}) of the occurrences the plan takes the place of
     * @param movements what the plan moves instead and on top
     */
    public record Active(
            RepaymentPlan plan,
            RepaymentSettings settings,
            List<RepaymentFunding> fundings,
            RepaymentScenarios.Result result,
            Map<Long, Money> transfersToday,
            List<Long> accountIds,
            Set<String> replacedOrders,
            List<Projection.Movement> movements) {}

    /** What the scenarios are computed from, and what the projection has to leave out and add for it. */
    private record Prepared(
            RepaymentScenarios.Situation situation,
            Map<Long, Money> transfersToday,
            Set<String> replacedOrders,
            List<Projection.Movement> fromSources) {

        List<Long> accountIds() {
            return situation.accounts().stream()
                    .map(RepaymentScenarios.Account::id)
                    .toList();
        }
    }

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

    @Transactional(readOnly = true)
    public List<RepaymentFunding> fundings() {
        return repository.fundings();
    }

    /**
     * The scenarios for a financing (ADR-0015 §2); nothing is saved. The other financings stay as they are planned.
     *
     * @param fundings {@code null} = the saved ones
     */
    @Transactional(readOnly = true)
    public Comparison compare(
            long financingId,
            RepaymentSettings settings,
            RepaymentPlan.Choice choice,
            List<RepaymentFunding> fundings) {
        Prepared prepared = prepare(
                financingId, settings, choice, fundings == null ? repository.fundings() : fundings, clock.today());
        return new Comparison(
                RepaymentScenarios.compute(prepared.situation(), settings, choice),
                prepared.transfersToday(),
                prepared.accountIds());
    }

    /**
     * The plan in force, or empty if no scenario is chosen for a running financing.
     *
     * @param until the last day that is needed; the calculation runs at least until the last payment
     * @throws FinancingRuleViolation if it can't be computed any more, e.g. because an account was closed
     */
    @Transactional(readOnly = true, noRollbackFor = FinancingRuleViolation.class)
    public Optional<Active> active(LocalDate until) {
        LocalDate today = clock.today();
        RepaymentSettings settings = repository.settings().orElse(null);
        List<RepaymentPlan> plans = repository.findAll();
        if (settings == null || plans.isEmpty()) {
            return Optional.empty();
        }
        Map<Long, FinancingService.Planned> running = financings.list().stream()
                .filter(p -> !p.financing().isOneOff() && !p.schedule().isPaidOffOn(today))
                .collect(Collectors.toMap(p -> p.financing().id(), Function.identity()));
        RepaymentPlan plan = plans.stream()
                .filter(p -> running.containsKey(p.financingId()))
                .max(Comparator.comparing((RepaymentPlan p) -> running.get(p.financingId())
                                .schedule()
                                .balloon()
                                .isPresent())
                        .thenComparing(
                                p -> running.get(p.financingId()).schedule().payoffDate()))
                .orElse(null);
        if (plan == null) {
            return Optional.empty();
        }
        List<RepaymentFunding> fundings = repository.fundings();
        Prepared prepared = prepare(plan.financingId(), settings, plan.choice(), fundings, until);
        RepaymentScenarios.Result result = RepaymentScenarios.follow(
                prepared.situation(), settings, plan.choice(), plan.scenario(), YearMonth.from(until));
        List<Projection.Movement> movements = new ArrayList<>(prepared.fromSources());
        movements.addAll(result.movements());
        return Optional.of(new Active(
                plan,
                settings,
                fundings,
                result,
                prepared.transfersToday(),
                prepared.accountIds(),
                prepared.replacedOrders(),
                movements));
    }

    private Prepared prepare(
            long financingId,
            RepaymentSettings settings,
            RepaymentPlan.Choice choice,
            List<RepaymentFunding> fundings,
            LocalDate until) {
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
        LocalDate planEnd = YearMonth.from(base.payoffDate() == null ? today : base.payoffDate())
                .plusMonths(base.balloon().isPresent() ? settings.loanMonths() : 0)
                .atEndOfMonth();
        LocalDate end = until.isAfter(planEnd) ? until : planEnd;
        List<FinancingService.Planned> others = financings.list().stream()
                .filter(p -> p.financing().id() != financingId
                        && open.containsKey(p.financing().accountId()))
                .toList();

        List<Projection.Movement> movements = new ArrayList<>();
        bookings.bookingsAfter(today).stream()
                .filter(m -> !m.date().isAfter(end))
                .forEach(movements::add);
        List<RepaymentScenarios.Transfer> transfers = new ArrayList<>();
        Long annualCosts = accounts.annualCostsReserve()
                .filter(id -> open.containsKey(id)
                        && id != settings.mainAccountId()
                        && id != settings.reserveAccountId()
                        && id != settings.savingsAccountId())
                .orElse(null);
        check(fundings, settings, annualCosts, others, open);
        Set<Long> replacedTargets = replacedTargets(settings, annualCosts, fundings);
        Set<String> replacedOrders = new HashSet<>();
        Map<Long, StandingOrder> orders =
                standingOrders.list(null).stream().collect(Collectors.toMap(StandingOrder::id, Function.identity()));
        YearMonth current = YearMonth.from(today);
        List<Occurrence> thisMonth = standingOrders.occurrences(current.atDay(1), current.atEndOfMonth()).stream()
                .filter(Occurrence::counts)
                .toList();
        // this month's transfers can still be changed as long as none of them is due yet
        boolean routeCurrent = settings.isAutomatic()
                && thisMonth.stream()
                        .filter(o -> !o.dueDate().isAfter(today))
                        .noneMatch(o -> isReplaced(settings, replacedTargets, orders.get(o.standingOrderId())));
        for (Occurrence occurrence : standingOrders.occurrences(Projection.start(today), end)) {
            if (occurrence.status() != OccurrenceStatus.PLANNED) {
                continue;
            }
            StandingOrder order = orders.get(occurrence.standingOrderId());
            boolean regular = isMonthlyTransferFrom(settings.mainAccountId(), order);
            YearMonth month = YearMonth.from(occurrence.dueDate());
            if (isReplaced(settings, replacedTargets, order) && (month.isAfter(current) || routeCurrent)) {
                ProjectionService.effects(order, occurrence).forEach(m -> replacedOrders.add(m.source()));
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

        Map<Long, RepaymentPlan> plans = repository.findAll().stream()
                .collect(Collectors.toMap(RepaymentPlan::financingId, Function.identity()));
        List<Projection.Movement> fromSources = others.stream()
                .flatMap(p -> fromSource(p, plans.get(p.financing().id()), settings, today, end).stream())
                .toList();
        movements.addAll(fromSources);

        RepaymentScenarios.Situation situation = new RepaymentScenarios.Situation(
                today,
                balances(open.values(), today),
                movements,
                transfers,
                oneOffs(others, plans, fundings, today),
                date -> Money.sum(
                        others.stream().map(p -> p.schedule().remainingOn(date)).toList()),
                financing,
                financings.storedPayments(financingId),
                annualCosts == null
                        ? null
                        : new RepaymentScenarios.AnnualCosts(
                                annualCosts, bills(settings.mainAccountId(), orders, today, end)),
                routeCurrent
                        ? currentFlow(
                                settings,
                                replacedTargets,
                                annualCosts,
                                orders,
                                thisMonth,
                                others,
                                base,
                                financing.accountId(),
                                today)
                        : null,
                transferDay(settings, replacedTargets, orders.values(), today));
        return new Prepared(situation, transfersToday(settings, orders.values(), today), replacedOrders, fromSources);
    }

    /**
     * Puts a scenario in force: saves it with the assumptions and the fundings, and writes its future extra payments
     * (ADR-0015 §3), replacing those of an earlier one.
     *
     * @param fundings {@code null} = leave them as they are
     */
    @Transactional
    public void save(RepaymentPlan plan, RepaymentSettings settings, List<RepaymentFunding> fundings) {
        RepaymentScenarios.Result result =
                compare(plan.financingId(), settings, plan.choice(), fundings).scenarios().results().stream()
                        .filter(r -> r.scenario() == plan.scenario())
                        .findFirst()
                        .orElseThrow(() -> new FinancingRuleViolation(
                                FINANCING_INVALID, "Dieses Szenario gibt es für die Finanzierung nicht."));
        saveSettings(settings);
        repository.save(plan);
        if (fundings != null) {
            repository.saveFundings(fundings);
        }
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

    /** Only for payments in one sum of the other financings; those of one that is paid off by now don't matter. */
    private static void check(
            List<RepaymentFunding> fundings,
            RepaymentSettings settings,
            Long annualCosts,
            List<FinancingService.Planned> others,
            Map<Long, AccountDetails> open) {
        for (RepaymentFunding funding : fundings) {
            FinancingService.Planned other = others.stream()
                    .filter(p -> p.financing().id() == funding.financingId())
                    .findFirst()
                    .orElse(null);
            if (other == null || !paysInOneSum(other)) {
                continue;
            }
            String name = "„" + other.financing().name() + "“";
            long account = funding.accountId();
            requireOpen(open, account);
            if (account == settings.mainAccountId()
                    || account == other.financing().accountId()
                    || Objects.equals(annualCosts, account)
                    || Objects.equals(settings.spendingAccountId(), account)) {
                throw invalid("„" + open.get(account).name() + "“ kann nicht für " + name
                        + " genommen werden, das Konto hat schon eine andere Aufgabe.");
            }
            if (funding.kind() == RepaymentFunding.Kind.SAVE
                    && open.get(account).kind() == AccountKind.BROKERAGE) {
                throw invalid("Für " + name + " lässt sich nicht auf einem Depot ansparen. Bitte ein anderes Konto.");
            }
        }
    }

    private static boolean paysInOneSum(FinancingService.Planned planned) {
        return planned.financing().isOneOff() || planned.schedule().balloon().isPresent();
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

    /** A balloon payment counts too, unless its own plan is to finance it. */
    private static List<RepaymentScenarios.OneOff> oneOffs(
            List<FinancingService.Planned> others,
            Map<Long, RepaymentPlan> plans,
            List<RepaymentFunding> fundings,
            LocalDate today) {
        Map<Long, RepaymentFunding> byFinancing =
                fundings.stream().collect(Collectors.toMap(RepaymentFunding::financingId, Function.identity()));
        return others.stream()
                .filter(RepaymentPlanService::paysInOneSum)
                .filter(p -> !plans.containsKey(p.financing().id())
                        || plans.get(p.financing().id()).scenario() != RepaymentPlan.Scenario.FINANCE)
                .flatMap(p -> p.schedule().rows().stream()
                        .filter(r -> r.balloon() && r.counts() && r.dueDate().isAfter(today))
                        .map(r -> new RepaymentScenarios.OneOff(
                                p.financing().id(),
                                p.financing().name(),
                                r.dueDate(),
                                r.payment(),
                                p.financing().accountId(),
                                byFinancing.get(p.financing().id()))))
                .sorted(Comparator.comparing(RepaymentScenarios.OneOff::dueDate))
                .toList();
    }

    /** The planned extra payments of another financing come from the account its own plan names, with the fee. */
    private static List<Projection.Movement> fromSource(
            FinancingService.Planned other,
            RepaymentPlan plan,
            RepaymentSettings settings,
            LocalDate today,
            LocalDate end) {
        if (plan == null || plan.choice().sourceAccountId() == null) {
            return List.of();
        }
        Set<LocalDate> planned = other.financing().extraPayments().stream()
                .filter(FinancingExtraPayment::fromPlan)
                .map(FinancingExtraPayment::dueDate)
                .collect(Collectors.toSet());
        List<Projection.Movement> result = new ArrayList<>();
        for (FinancingSchedule.Row row : other.schedule().between(Projection.start(today), end)) {
            if (row.kind() == PaymentKind.EXTRA && row.counts() && planned.contains(row.dueDate())) {
                String source = "plan:source-" + other.financing().id() + ":" + row.dueDate();
                Money fee = Money.ofCents(Math.round(row.payment().cents() * settings.feePermille() / 1000.0));
                result.add(new Projection.Movement(
                        source,
                        row.dueDate(),
                        plan.choice().sourceAccountId(),
                        row.payment().plus(fee).negate()));
                result.add(new Projection.Movement(
                        source, row.dueDate(), other.financing().accountId(), row.payment()));
            }
        }
        return result;
    }

    /** The day of the largest transfer that the plan replaces; without one the last day, when the income is there. */
    private static int transferDay(
            RepaymentSettings settings, Set<Long> replacedTargets, Collection<StandingOrder> orders, LocalDate today) {
        return orders.stream()
                .filter(o -> isReplaced(settings, replacedTargets, o) && !o.isEndedOn(today))
                .max(Comparator.comparing(o -> o.amountOn(today)))
                .map(o -> o.anchorDate().getDayOfMonth())
                .orElse(31);
    }

    /** Costs on the main account that come less often than monthly, until a year after {@code end}. */
    private List<RepaymentScenarios.Bill> bills(
            long mainAccountId, Map<Long, StandingOrder> orders, LocalDate today, LocalDate end) {
        return standingOrders.occurrences(Projection.start(today), end.plusYears(1)).stream()
                .filter(o -> o.status() == OccurrenceStatus.PLANNED)
                .filter(o -> isBill(mainAccountId, orders.get(o.standingOrderId())))
                .map(o -> new RepaymentScenarios.Bill(o.dueDate(), o.amount()))
                .toList();
    }

    private static boolean isBill(long mainAccountId, StandingOrder order) {
        return order.kind() == StandingOrderKind.EXPENSE
                && order.interval() != Interval.MONTHLY
                && order.accountId() == mainAccountId;
    }

    /** What the whole current month, past days included, leaves on the main account before anything is put aside. */
    private Money currentFlow(
            RepaymentSettings settings,
            Set<Long> replacedTargets,
            Long annualCosts,
            Map<Long, StandingOrder> orders,
            List<Occurrence> thisMonth,
            List<FinancingService.Planned> others,
            FinancingSchedule base,
            long payer,
            LocalDate today) {
        long main = settings.mainAccountId();
        YearMonth month = YearMonth.from(today);
        List<Money> flows = new ArrayList<>();
        bookings.bookingsAfter(today).stream()
                .filter(m -> m.accountId() == main && YearMonth.from(m.date()).equals(month))
                .forEach(m -> flows.add(m.amount()));
        for (Occurrence occurrence : thisMonth) {
            StandingOrder order = orders.get(occurrence.standingOrderId());
            if (!isReplaced(settings, replacedTargets, order) && (annualCosts == null || !isBill(main, order))) {
                ProjectionService.effects(order, occurrence).stream()
                        .filter(m -> m.accountId() == main)
                        .forEach(m -> flows.add(m.amount()));
            }
        }
        List<FinancingSchedule> schedules = new ArrayList<>();
        others.stream()
                .filter(p -> p.financing().accountId() == main && !p.financing().isOneOff())
                .forEach(p -> schedules.add(p.schedule()));
        if (payer == main) {
            schedules.add(base);
        }
        schedules.stream()
                .flatMap(s -> s.between(month.atDay(1), month.atEndOfMonth()).stream())
                .filter(r -> r.counts() && !r.balloon() && r.kind() == PaymentKind.INSTALLMENT)
                .forEach(r -> flows.add(r.payment().negate()));
        return Money.sum(flows).minus(settings.livingCosts());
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

    private static boolean isReplaced(RepaymentSettings settings, Set<Long> replacedTargets, StandingOrder order) {
        return isMonthlyTransferFrom(settings.mainAccountId(), order) && replacedTargets.contains(order.toAccountId());
    }

    /** The monthly amount takes the place of the transfers there; an automatic one covers the annual costs too. */
    private static Set<Long> replacedTargets(
            RepaymentSettings settings, Long annualCosts, List<RepaymentFunding> fundings) {
        Set<Long> result = new HashSet<>(Set.of(settings.reserveAccountId()));
        result.add(settings.savingsAccountId());
        fundings.stream()
                .filter(f -> f.kind() == RepaymentFunding.Kind.SAVE)
                .map(RepaymentFunding::accountId)
                .forEach(result::add);
        if (settings.isAutomatic() && annualCosts != null) {
            result.add(annualCosts);
        }
        return result;
    }
}
