package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.ledger.domain.AccountKind;
import financeflow.planning.domain.RepaymentPlan.Choice;
import financeflow.planning.domain.RepaymentPlan.Scenario;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Ways to pay off a financing, compared by the wealth at its end (ADR-0015, WP-57). Every scenario runs through the
 * same months with the same income and costs; only the routing of the monthly amount and the extra payments differ.
 * Computed on request, nothing is stored.
 *
 * @param horizon end of the month in which the last payment without a plan is due; if a scenario needs a new loan, the
 *     end of the month in which that would be paid off
 * @param best the scenario with the highest wealth; the first one on a tie
 * @param mainMonthly what the main account gains or loses per month without extra payments, on average over the next 12
 *     full months before the last payment; {@code null} if there is none
 */
public record RepaymentScenarios(LocalDate horizon, List<Result> results, Scenario best, Money mainMonthly) {

    /** Less than this apart is no difference: the assumptions are less exact than that. */
    static final Money CLOSE = Money.ofCents(50_000);

    private static final int MAIN_MONTHS = 12;

    /** Cents; automatic amounts are multiples of it, so a standing order rarely changes. */
    private static final long STEP = 1_000;

    /** Cents; a smaller drop of the savings rate is ignored. */
    private static final long MIN_CHANGE = 1_000;

    /**
     * An account at the end of today.
     *
     * @param balance a depot's market value
     * @param paidIn a depot's booked balance; the rest is gain. Ignored for other kinds
     */
    public record Account(long id, AccountKind kind, Money balance, Money paidIn) {}

    /** A monthly standing transfer out of the main account that stays as it is. */
    public record Transfer(long toAccountId, YearMonth month, Money amount) {}

    /**
     * The account marked for the yearly costs (WP-58). Costs that come less often than monthly are paid from it.
     *
     * @param bills after today, also some from after the horizon; those up to it are among the movements
     */
    public record AnnualCosts(long accountId, List<Bill> bills) {}

    /** @param amount positive */
    public record Bill(LocalDate date, Money amount) {}

    /**
     * A payment in one sum of another private financing: a one-off financing or a balloon payment.
     *
     * @param accountId pays it
     * @param funding where the money comes from; {@code null} = saved up on the savings account
     */
    public record OneOff(
            long financingId, String name, LocalDate dueDate, Money amount, long accountId, RepaymentFunding funding) {

        boolean fromExisting() {
            return funding != null && funding.kind() == RepaymentFunding.Kind.EXISTING;
        }
    }

    /** @param saved what was set aside or taken from existing money, at most the amount; the rest comes from its account */
    public record Saved(OneOff oneOff, Money saved) {}

    /**
     * What the app knows.
     *
     * @param accounts every open private account
     * @param movements everything dated after today up to the horizon, except the financing itself and, from next
     *     month on, the transfers that the monthly amount replaces
     * @param transfers the monthly transfers among them, for {@link Phase}
     * @param oneOffs due after today, by due date; their payments are among the movements up to the horizon
     * @param otherDebts remaining debts of the other private financings at the end of a day
     * @param financing without the plan's own future extra payments
     * @param annualCosts {@code null} if no account is marked for them
     * @param currentFlow what the whole current month leaves on the main account before anything is put aside;
     *     {@code null} if this month's transfers are already made. Only used for an automatic amount
     * @param transferDay day of the month on which the monthly amount is transferred, for {@link Result#movements()}
     */
    public record Situation(
            LocalDate today,
            List<Account> accounts,
            List<Projection.Movement> movements,
            List<Transfer> transfers,
            List<OneOff> oneOffs,
            Function<LocalDate, Money> otherDebts,
            Financing financing,
            Map<StoredPayment.Key, StoredPayment> stored,
            AnnualCosts annualCosts,
            Money currentFlow,
            int transferDay) {}

    /**
     * @param wealth at the horizon
     * @param finalPayment the balloon payment; 0 if there is none (any more)
     * @param newLoan what savings don't cover of it
     * @param interest of the financing after today
     * @param payoffDate of the financing, or of the new loan if there is one
     * @param mainMonthly see {@link RepaymentScenarios}
     * @param saleTax for selling depot shares until the horizon
     * @param savingsMonthly the most that is set aside for the financing in a month
     * @param phases the monthly transfers, one entry per stretch of months with the same ones
     * @param saved for each one-off payment what was set aside when it was due, or until the horizon
     * @param overdrafts the first month each account falls below zero
     * @param course today and each month end
     * @param months the transfers of each month with what is there at its end (WP-58)
     * @param movements everything the plan moves between accounts on top of {@link Situation#movements()} and the
     *     financing's own payments, with the interest of savings accounts but without what depots gain; for the
     *     projection (ADR-0015 §4)
     */
    public record Result(
            Scenario scenario,
            Money wealth,
            Money differenceToBest,
            Money finalPayment,
            NewLoan newLoan,
            Money interest,
            Money fees,
            Money saleTax,
            Money savingsMonthly,
            LocalDate payoffDate,
            List<Extra> extraPayments,
            List<Phase> phases,
            List<Saved> saved,
            List<Overdraft> overdrafts,
            List<Point> course,
            List<Month> months,
            Money mainMonthly,
            List<Projection.Movement> movements) {

        /** Practically as good as the best one. */
        public boolean closeToBest() {
            return differenceToBest.plus(CLOSE).isPositive();
        }

        private Result comparedTo(Money best) {
            return new Result(
                    scenario,
                    wealth,
                    wealth.minus(best),
                    finalPayment,
                    newLoan,
                    interest,
                    fees,
                    saleTax,
                    savingsMonthly,
                    payoffDate,
                    extraPayments,
                    phases,
                    saved,
                    overdrafts,
                    course,
                    months,
                    mainMonthly,
                    movements);
        }
    }

    /** @param interest over the whole term */
    public record NewLoan(Money amount, Money installment, Money interest) {}

    /**
     * An extra payment with its fee and where the money came from; the three parts add up to amount + fee.
     *
     * @param fromMain what savings and source account couldn't cover
     */
    public record Extra(LocalDate date, Money amount, Money fee, Money fromSavings, Money fromSource, Money fromMain) {}

    /** What a monthly transfer is for. */
    public enum Purpose {
        RESERVE,
        /** A {@link OneOff}. */
        ONE_OFF,
        /** The compared financing: its yearly extra payments and the balloon payment. */
        FINANCING,
        /** The account that comes first once. */
        FIRST,
        /** Everything else: standing transfers and what is left for the depot. */
        OTHER
    }

    /** @param financingId only for {@link Purpose#ONE_OFF} and {@link Purpose#FINANCING} */
    public record Target(Purpose purpose, long accountId, Long financingId) {

        static final Comparator<Target> ORDER = Comparator.comparing(Target::purpose)
                .thenComparing(Target::accountId)
                .thenComparing(Target::financingId, Comparator.nullsFirst(Comparator.naturalOrder()));

        static Target other(long accountId) {
            return new Target(Purpose.OTHER, accountId, null);
        }
    }

    public record Phase(YearMonth from, YearMonth to, Map<Target, Money> amounts) {}

    /**
     * @param pots what goes where, and the pots that get nothing this month
     * @param left what the month leaves on the main account after that, extra payments aside
     * @param annualCosts what goes back from the annual-costs account to the main account for this month's bills
     */
    public record Month(YearMonth month, List<Pot> pots, Money left, Money annualCosts) {}

    /**
     * @param amount this month, can be 0
     * @param balance at the end of the month; only the target's own share if several share an account
     */
    public record Pot(Target target, Money amount, Money balance) {}

    public record Overdraft(long accountId, YearMonth month, Money balance) {}

    /**
     * The end of a day; wealth = balances − gainsTax − debt − otherDebts − newLoan.
     *
     * @param balances in the order of {@link Situation#accounts()}
     * @param gainsTax what selling the depots would cost
     * @param debt what is left of the financing
     * @param newLoan what is left of it
     */
    public record Point(
            LocalDate date,
            Money wealth,
            List<Money> balances,
            Money gainsTax,
            Money debt,
            Money otherDebts,
            Money newLoan) {}

    /**
     * @throws FinancingRuleViolation if the financing can't be planned, or a chosen date is taken or too late
     */
    public static RepaymentScenarios compute(Situation situation, RepaymentSettings settings, Choice choice) {
        Financing financing = situation.financing();
        require(!financing.isOneOff(), "Für eine Einmalzahlung gibt es keinen Tilgungsplan.");
        FinancingSchedule base = financing.schedule(situation.stored());
        require(!base.isPaidOffOn(situation.today()), "„" + financing.name() + "“ ist schon abbezahlt.");
        LocalDate end = base.payoffDate();
        boolean balloon = base.balloon().isPresent();

        List<Scenario> scenarios = new ArrayList<>();
        if (balloon) {
            scenarios.add(Scenario.FINANCE);
            scenarios.add(Scenario.SAVE);
        } else {
            scenarios.add(Scenario.CONTINUE);
        }
        if (choice.onceAmount().isPositive()) {
            scenarios.add(Scenario.ONCE);
        }
        if (choice.yearlyAmount().isPositive()) {
            scenarios.add(Scenario.YEARLY);
        }

        List<Run> runs = new ArrayList<>();
        for (Scenario scenario : scenarios) {
            List<FinancingExtraPayment> extras = choice.extraPayments(scenario, situation.today(), end);
            for (FinancingExtraPayment extra : extras) {
                require(
                        financing.extraPayments().stream()
                                .noneMatch(e -> e.dueDate().equals(extra.dueDate())),
                        "Am " + Financing.germanDate(extra.dueDate())
                                + " ist schon eine Sondertilgung geplant. Bitte ein anderes Datum wählen.");
            }
            if (scenario.hasExtraPayments() && extras.isEmpty()) {
                require(
                        !choice.onceDate().isAfter(situation.today()),
                        "Am " + Financing.germanDate(choice.onceDate()) + " ist die Finanzierung schon abbezahlt.");
            }
            runs.add(new Run(situation, settings, choice, scenario, base, extras));
        }

        List<Result> results = runs.stream().map(r -> r.bestSplit(balloon)).toList();
        YearMonth horizon = YearMonth.from(end);
        long installment = results.stream()
                .mapToLong(r -> r.newLoan().installment().cents())
                .max()
                .orElse(0);
        if (installment > 0) { // a new loan's interest only shows once it is paid off
            YearMonth paidOff = horizon.plusMonths(settings.loanMonths());
            results = runs.stream().map(r -> r.simulate(paidOff, installment)).toList();
            horizon = paidOff;
        }

        Result best = results.stream()
                .reduce((a, b) -> b.wealth().compareTo(a.wealth()) > 0 ? b : a)
                .orElseThrow();
        return new RepaymentScenarios(
                horizon.atEndOfMonth(),
                results.stream().map(r -> r.comparedTo(best.wealth())).toList(),
                best.scenario(),
                results.getFirst().mainMonthly());
    }

    /**
     * The chosen scenario alone, which every other page follows (ADR-0015 §4). Same rules as {@link #compute}.
     *
     * @param until runs at least to the last payment, or longer if this month is later
     */
    public static Result follow(
            Situation situation, RepaymentSettings settings, Choice choice, Scenario scenario, YearMonth until) {
        FinancingSchedule base = situation.financing().schedule(situation.stored());
        List<FinancingExtraPayment> extras = choice.extraPayments(scenario, situation.today(), base.payoffDate());
        Run run = new Run(situation, settings, choice, scenario, base, extras);
        Result result = run.bestSplit(base.balloon().isPresent());
        YearMonth last = YearMonth.from(base.payoffDate());
        return until.isAfter(last)
                ? run.simulate(until, result.newLoan().installment().cents())
                : result;
    }

    /** One scenario; {@link #simulate} runs it once with the current {@link #rates}. */
    private static final class Run {

        private final Situation situation;
        private final RepaymentSettings settings;
        private final Choice choice;
        private final Scenario scenario;
        private final FinancingSchedule base;
        private final FinancingSchedule schedule;
        private final List<LocalDate> planned;
        private final Map<YearMonth, List<Projection.Movement>> movements = new HashMap<>();
        /** What goes to savings for the financing per month, from that month on; less if less is left. */
        private final NavigableMap<YearMonth, Long> rates = new TreeMap<>();
        /** The most that could be put aside in a month of the last simulation. */
        private long most;
        /** See {@link Result#movements()}; of the last simulation. */
        private List<Projection.Movement> moved = List.of();

        Run(
                Situation situation,
                RepaymentSettings settings,
                Choice choice,
                Scenario scenario,
                FinancingSchedule base,
                List<FinancingExtraPayment> extras) {
            this.situation = situation;
            this.settings = settings;
            this.choice = choice;
            this.scenario = scenario;
            this.base = base;
            this.planned = extras.stream().map(FinancingExtraPayment::dueDate).toList();
            List<FinancingExtraPayment> all =
                    new ArrayList<>(situation.financing().extraPayments());
            all.addAll(extras);
            this.schedule = situation.financing().withExtraPayments(all).schedule(situation.stored());
            for (Projection.Movement movement : situation.movements()) {
                movements
                        .computeIfAbsent(YearMonth.from(movement.date()), m -> new ArrayList<>())
                        .add(movement);
            }
        }

        /**
         * Rule 4 of ADR-0015 §2: how much goes to savings for the financing. Without a goal it is the entered share.
         * Otherwise, from one goal to the next, the smallest whole-euro amount that leaves no goal shorter of money
         * than saving everything would.
         */
        Result bestSplit(boolean balloon) {
            YearMonth from = YearMonth.from(situation.today());
            rates.put(from, 0L);
            simulate();
            long all = most;
            List<YearMonth> goals = goals(balloon);
            if (goals.isEmpty()) {
                rates.put(from, settings.savingsShare().cents());
            } else if (scenario == Scenario.SAVE && choice.savingsMonthly() != null) {
                rates.put(from, Math.min(all, choice.savingsMonthly().cents()));
            } else {
                for (YearMonth goal : goals) {
                    long smallest = smallestRate(from, all);
                    Map.Entry<YearMonth, Long> before = rates.lowerEntry(from);
                    if (before != null && before.getValue() - smallest < MIN_CHANGE) {
                        rates.remove(from); // not worth changing a standing order
                    } else {
                        rates.put(from, smallest);
                    }
                    from = goal.plusMonths(1);
                }
            }
            return simulate();
        }

        /** The months in which savings are needed for the financing. */
        private List<YearMonth> goals(boolean balloon) {
            List<YearMonth> goals = new ArrayList<>();
            if (scenario == Scenario.YEARLY) {
                planned.stream().filter(d -> !isOnce(d)).map(YearMonth::from).forEach(goals::add);
            }
            if (balloon && scenario != Scenario.FINANCE) {
                goals.add(YearMonth.from(base.payoffDate()));
            }
            return goals.stream().distinct().sorted().toList();
        }

        private long smallestRate(YearMonth from, long all) {
            rates.put(from, all);
            List<Money> least = shortfalls(simulate());
            long low = 0;
            long high = (all + 99) / 100; // whole euros; high always works
            while (low < high) {
                long middle = (low + high) / 2;
                rates.put(from, Math.min(all, middle * 100));
                if (shortfalls(simulate()).equals(least)) {
                    high = middle;
                } else {
                    low = middle + 1;
                }
            }
            return Math.min(all, high * 100);
        }

        private List<Money> shortfalls(Result result) {
            List<Money> missing = new ArrayList<>();
            missing.add(result.newLoan().amount());
            result.extraPayments().stream()
                    .filter(e -> !isOnce(e.date()))
                    .map(Extra::fromMain)
                    .forEach(missing::add);
            return missing;
        }

        private boolean isOnce(LocalDate date) {
            return choice.onceAmount().isPositive() && date.equals(choice.onceDate());
        }

        private Result simulate() {
            return simulate(YearMonth.from(base.payoffDate()), 0);
        }

        /**
         * @param until months after the last payment only happen if a scenario has a new loan
         * @param installment the highest new loan installment of all scenarios. After the last payment everyone has the
         *     same money: who pays less than this invests the difference
         */
        private Result simulate(YearMonth until, long installment) {
            Balances balances = new Balances(situation.accounts(), settings);
            long main = settings.mainAccountId();
            long payer = situation.financing().accountId();
            YearMonth current = YearMonth.from(situation.today());
            YearMonth last = YearMonth.from(base.payoffDate());
            SetAside setAside = new SetAside(situation.oneOffs(), settings, balances);
            moved = new ArrayList<>();

            List<Extra> extras = new ArrayList<>();
            List<Point> course = new ArrayList<>();
            Map<Long, Overdraft> overdrafts = new LinkedHashMap<>();
            Map<YearMonth, Map<Target, Money>> routed = new TreeMap<>();
            long newLoan = 0;
            long openLoan = 0;
            long finalPayment = 0;
            Long mainBefore = null;
            long pocketMoney = settings.spendingAccountId() == null ? 0 : balances.of(settings.spendingAccountId());
            Money mainMonthly = null;
            course.add(point(balances, situation.today(), 0));
            List<Month> months = new ArrayList<>();
            most = 0;

            for (YearMonth month = current; !month.isAfter(until); month = month.plusMonths(1)) {
                boolean full = month.isAfter(current);
                boolean after = month.isAfter(last);
                if (full) {
                    mainBefore = mainBefore == null ? (Long) balances.of(main) : mainBefore;
                    grow(balances, month);
                }
                long mainStart = balances.of(main);
                release(balances, setAside, month);
                for (Projection.Movement movement : movements.getOrDefault(month, List.of())) {
                    balances.move(movement.accountId(), movement.amount().cents());
                }
                long billsPaid = payBills(balances, month);
                balances.move(main, -livingCosts(month, full));

                long paid = 0;
                for (FinancingSchedule.Row row : due(schedule, month)) {
                    if (row.kind() == PaymentKind.INSTALLMENT && !row.balloon()) {
                        balances.move(payer, -row.payment().cents());
                        paid += row.payment().cents();
                    } else if (row.kind() == PaymentKind.EXTRA && !planned.contains(row.dueDate())) {
                        balances.move(payer, -row.payment().cents());
                    }
                }
                long before = due(base, month).stream()
                        .filter(r -> r.kind() == PaymentKind.INSTALLMENT && !r.balloon())
                        .mapToLong(r -> r.payment().cents())
                        .sum();
                long freed = Math.max(0, before - paid); // rule 6: an installment that is no longer due
                transfer(balances, "freed", transferDate(month), payer, settings.savingsAccountId(), freed);
                spend(balances, month, pocketMoney);
                boolean routing = full || (settings.isAutomatic() && situation.currentFlow() != null);
                long flow = 0;
                long loanDue = after && !month.isAfter(last.plusMonths(settings.loanMonths())) ? installment : 0;
                if (routing) {
                    flow = (full
                                    ? balances.of(main) - mainStart
                                    : situation.currentFlow().cents())
                            - loanDue;
                    long amount = settings.isAutomatic()
                            ? roundDown(flow - settings.buffer().cents())
                            : settings.monthlyAmount().cents();
                    most = Math.max(most, amount);
                    // nothing left to save for once the last payment is made
                    routed.put(
                            month,
                            route(
                                    balances,
                                    setAside,
                                    month,
                                    amount,
                                    after
                                            ? settings.savingsShare().cents()
                                            : rates.floorEntry(month).getValue(),
                                    after));
                    if (freed > 0) {
                        routed.get(month)
                                .merge(Target.other(settings.savingsAccountId()), Money.ofCents(freed), Money::plus);
                        flow += freed; // it is among the transfers now
                    }
                }
                long left = flow
                        - Money.sum(routed.getOrDefault(month, Map.of()).values())
                                .cents();
                if (after) {
                    long owed = openLoan + Math.round(openLoan * loanRate());
                    long own = loan(newLoan).installment().cents();
                    long payment = Math.min(owed, own);
                    openLoan = owed - payment;
                    balances.move(payer, -payment);
                    book("loan", transferDate(month), payer, -payment);
                    invest(balances, routed.get(month), month, loanDue - own);
                }

                for (FinancingSchedule.Row row : due(schedule, month)) {
                    if (row.kind() == PaymentKind.EXTRA && planned.contains(row.dueDate())) {
                        extras.add(pay(balances, setAside, row));
                    } else if (row.balloon()) {
                        finalPayment = row.payment().cents();
                        long savings = settings.savingsAccountId();
                        long saved = balances.take(savings, finalPayment, floor(setAside, savings));
                        book("balloon", row.dueDate(), savings, -saved);
                        book("balloon", row.dueDate(), payer, finalPayment); // a new loan pays the rest
                        newLoan = finalPayment - saved;
                        openLoan = newLoan;
                    }
                }

                if (routing) {
                    months.add(new Month(
                            month,
                            pots(balances, setAside, month, routed.get(month), after),
                            Money.ofCents(left),
                            Money.ofCents(billsPaid)));
                }
                YearMonth now = month;
                balances.negative()
                        .forEach((account, balance) ->
                                overdrafts.putIfAbsent(account, new Overdraft(account, now, Money.ofCents(balance))));
                LocalDate monthEnd = month.atEndOfMonth();
                if (monthEnd.isAfter(situation.today())) { // otherwise it is the first point again
                    course.add(point(balances, monthEnd, openLoan));
                }
                long passed = ChronoUnit.MONTHS.between(current, month);
                if (full && passed <= MAIN_MONTHS && month.isBefore(last)) {
                    mainMonthly = Money.ofCents(Math.round((double) (balances.of(main) - mainBefore) / passed));
                }
            }

            return new Result(
                    scenario,
                    course.getLast().wealth(),
                    Money.ZERO,
                    Money.ofCents(finalPayment),
                    loan(newLoan),
                    Money.sum(schedule.rows().stream()
                            .filter(r -> r.dueDate().isAfter(situation.today()))
                            .map(FinancingSchedule.Row::interest)
                            .toList()),
                    Money.sum(extras.stream().map(Extra::fee).toList()),
                    Money.ofCents(balances.taxPaid),
                    routed.values().stream()
                            .flatMap(m -> m.entrySet().stream())
                            .filter(e -> e.getKey().purpose() == Purpose.FINANCING)
                            .map(Map.Entry::getValue)
                            .max(Comparator.naturalOrder())
                            .orElse(Money.ZERO),
                    newLoan > 0 ? schedule.payoffDate().plusMonths(settings.loanMonths()) : schedule.payoffDate(),
                    List.copyOf(extras),
                    phases(routed),
                    setAside.saved(),
                    List.copyOf(overdrafts.values()),
                    List.copyOf(course),
                    List.copyOf(months),
                    mainMonthly,
                    List.copyOf(moved));
        }

        /** Interest of savings accounts is part of what the plan moves; what depots gain is not (ADR-0011). */
        private void grow(Balances balances, YearMonth month) {
            List<Long> savings = situation.accounts().stream()
                    .filter(a -> a.kind() == AccountKind.SAVINGS)
                    .map(Account::id)
                    .toList();
            List<Long> before = savings.stream().map(balances::of).toList();
            balances.grow();
            for (int n = 0; n < savings.size(); n++) {
                long account = savings.get(n);
                book("interest-" + account, month.atDay(1), account, balances.of(account) - before.get(n));
            }
        }

        private void book(String source, LocalDate date, long account, long amount) {
            if (amount != 0) {
                moved.add(new Projection.Movement("plan:" + source + ":" + date, date, account, Money.ofCents(amount)));
            }
        }

        private void transfer(Balances balances, String source, LocalDate date, long from, long to, long amount) {
            balances.move(from, -amount);
            balances.move(to, amount);
            book(source, date, from, -amount);
            book(source, date, to, amount);
        }

        /** Takes up to {@code net} out of an account and remembers what really left it, tax included. */
        private long take(Balances balances, String source, LocalDate date, long account, long net, long floor) {
            long before = balances.of(account);
            long arrived = balances.take(account, net, floor);
            book(source, date, account, balances.of(account) - before);
            return arrived;
        }

        /** When the monthly amount is transferred; in the current month never before tomorrow. */
        private LocalDate transferDate(YearMonth month) {
            LocalDate date = month.atDay(Math.min(situation.transferDay(), month.lengthOfMonth()));
            LocalDate tomorrow = situation.today().plusDays(1);
            return date.isBefore(tomorrow) ? tomorrow : date;
        }

        /** Moves the money for what is due this month to the account that pays it. */
        private void release(Balances balances, SetAside setAside, YearMonth month) {
            for (OneOff oneOff : situation.oneOffs()) {
                if (!YearMonth.from(oneOff.dueDate()).equals(month)) {
                    continue;
                }
                String source = "one-off-" + oneOff.financingId();
                long got;
                if (oneOff.fromExisting()) {
                    long account = oneOff.funding().accountId();
                    got = take(
                            balances,
                            source,
                            oneOff.dueDate(),
                            account,
                            oneOff.amount().cents(),
                            floor(setAside, account));
                    balances.move(oneOff.accountId(), got);
                    book(source, oneOff.dueDate(), oneOff.accountId(), got);
                } else {
                    got = setAside.remove(oneOff);
                    transfer(balances, source, oneOff.dueDate(), setAside.account(oneOff), oneOff.accountId(), got);
                }
                setAside.done(oneOff, got);
            }
        }

        /**
         * What goes to the spending account is gone in the same month, except what its own planned payments need: the
         * account never falls below {@code before}, today's balance, because of this.
         */
        private void spend(Balances balances, YearMonth month, long before) {
            if (settings.spendingAccountId() == null) {
                return;
            }
            long account = settings.spendingAccountId();
            long arrived = situation.transfers().stream()
                    .filter(t -> t.month().equals(month) && t.toAccountId() == account)
                    .mapToLong(t -> t.amount().cents())
                    .sum();
            balances.move(account, -Math.clamp(balances.of(account) - before, 0L, arrived));
        }

        private static long roundDown(long cents) {
            return Math.max(0, Math.floorDiv(cents, STEP) * STEP);
        }

        /** The annual-costs account gives back what the month's rarer costs took from the main account. */
        private long payBills(Balances balances, YearMonth month) {
            if (situation.annualCosts() == null) {
                return 0;
            }
            long account = situation.annualCosts().accountId();
            long paid = 0;
            for (Bill bill : situation.annualCosts().bills()) {
                if (YearMonth.from(bill.date()).equals(month)) {
                    long part = take(
                            balances,
                            "bills",
                            bill.date(),
                            account,
                            bill.amount().cents(),
                            0);
                    balances.move(settings.mainAccountId(), part);
                    book("bills", bill.date(), settings.mainAccountId(), part);
                    paid += part;
                }
            }
            return paid;
        }

        private long bills(YearMonth from, YearMonth to) {
            return situation.annualCosts().bills().stream()
                    .filter(b -> !YearMonth.from(b.date()).isBefore(from)
                            && !YearMonth.from(b.date()).isAfter(to))
                    .mapToLong(b -> b.amount().cents())
                    .sum();
        }

        /**
         * What the annual-costs account needs this month: a twelfth of the next year's bills, or more if one of them
         * would come up short. The transfer only counts for bills from next month on, because it may be made after
         * this month's.
         */
        private long forAnnualCosts(Balances balances, YearMonth month) {
            if (situation.annualCosts() == null) {
                return 0;
            }
            long there = balances.of(situation.annualCosts().accountId());
            long need = Math.ceilDiv(bills(month.plusMonths(1), month.plusMonths(12)), 12L);
            for (int n = 1; n <= 12; n++) {
                need = Math.max(need, Math.ceilDiv(bills(month.plusMonths(1), month.plusMonths(n)) - there, (long) n));
            }
            return Math.ceilDiv(need, STEP) * STEP;
        }

        /** Everything that gets money this month or is a pot of its own. */
        private List<Pot> pots(
                Balances balances, SetAside setAside, YearMonth month, Map<Target, Money> routed, boolean after) {
            Map<Target, Money> all = withStanding(month, routed);
            all.putIfAbsent(new Target(Purpose.RESERVE, settings.reserveAccountId(), null), Money.ZERO);
            setAside.amounts.keySet().forEach(o -> all.putIfAbsent(forOneOff(setAside, o), Money.ZERO));
            if (savesForFinancing(after)) {
                all.putIfAbsent(forFinancing(), Money.ZERO);
            }
            if (situation.annualCosts() != null) {
                all.putIfAbsent(Target.other(situation.annualCosts().accountId()), Money.ZERO);
            }
            return all.entrySet().stream()
                    .map(e -> new Pot(
                            e.getKey(), e.getValue(), Money.ofCents(potBalance(balances, setAside, e.getKey()))))
                    .toList();
        }

        private long potBalance(Balances balances, SetAside setAside, Target target) {
            long there = balances.of(target.accountId());
            return switch (target.purpose()) {
                case RESERVE ->
                    settings.reserveAccountId() == settings.savingsAccountId()
                            ? Math.clamp(
                                    there - setAside.total(target.accountId()),
                                    0L,
                                    settings.reserveTarget().cents())
                            : there;
                case ONE_OFF -> setAside.of(target.financingId());
                case FINANCING -> Math.max(0, there - floor(setAside, target.accountId()));
                case FIRST, OTHER -> there;
            };
        }

        private boolean savesForFinancing(boolean after) {
            return !after && (base.balloon().isPresent() || scenario == Scenario.YEARLY);
        }

        private Target forFinancing() {
            return new Target(
                    Purpose.FINANCING,
                    settings.savingsAccountId(),
                    situation.financing().id());
        }

        private static Target forOneOff(SetAside setAside, OneOff oneOff) {
            return new Target(Purpose.ONE_OFF, setAside.account(oneOff), oneOff.financingId());
        }

        /** What must stay on an account: the reserve, if it is there, and what is set aside. */
        private long floor(SetAside setAside, long account) {
            return setAside.total(account)
                    + (settings.reserveAccountId() == account
                            ? settings.reserveTarget().cents()
                            : 0);
        }

        private void invest(Balances balances, Map<Target, Money> transfers, YearMonth month, long amount) {
            if (amount > 0) {
                transfer(
                        balances,
                        "invest",
                        transferDate(month),
                        settings.mainAccountId(),
                        settings.depotAccountId(),
                        amount);
                transfers.merge(Target.other(settings.depotAccountId()), Money.ofCents(amount), Money::plus);
            }
        }

        private double loanRate() {
            return settings.loanPermille() / 12_000.0;
        }

        private List<FinancingSchedule.Row> due(FinancingSchedule plan, YearMonth month) {
            LocalDate from = month.atDay(1).isAfter(situation.today())
                    ? month.atDay(1)
                    : situation.today().plusDays(1);
            return plan.between(from, month.atEndOfMonth()).stream()
                    .filter(FinancingSchedule.Row::counts)
                    .toList();
        }

        /** The current month only for its remaining days. */
        private long livingCosts(YearMonth month, boolean full) {
            long costs = settings.livingCosts().cents();
            int days = month.lengthOfMonth();
            return full ? costs : costs * (days - situation.today().getDayOfMonth()) / days;
        }

        /** Rule 3: first month, then the reserve up to its target, one-off payments, the financing, the depot. */
        private Map<Target, Money> route(
                Balances balances, SetAside setAside, YearMonth month, long amount, long toSavings, boolean after) {
            Map<Target, Long> amounts = new LinkedHashMap<>();
            long rest = amount;
            if (settings.isAutomatic()) {
                long annual = Math.min(rest, forAnnualCosts(balances, month));
                if (annual > 0) {
                    amounts.put(Target.other(situation.annualCosts().accountId()), annual);
                    rest -= annual;
                }
            }
            if (month.equals(settings.firstMonth())) {
                amounts.put(new Target(Purpose.FIRST, settings.firstAccountId(), null), rest);
            } else {
                long there = balances.of(settings.reserveAccountId()) - setAside.total(settings.reserveAccountId());
                long reserve = Math.clamp(settings.reserveTarget().cents() - there, 0, rest);
                amounts.put(new Target(Purpose.RESERVE, settings.reserveAccountId(), null), reserve);
                rest -= reserve;
                for (Map.Entry<OneOff, Long> entry : setAside.add(month, rest).entrySet()) {
                    amounts.put(forOneOff(setAside, entry.getKey()), entry.getValue());
                    rest -= entry.getValue();
                }
                long savings = Math.min(rest, toSavings);
                amounts.put(
                        savesForFinancing(after) ? forFinancing() : Target.other(settings.savingsAccountId()), savings);
                amounts.put(Target.other(settings.depotAccountId()), rest - savings);
            }
            Map<Target, Money> result = new TreeMap<>(Target.ORDER);
            amounts.forEach((target, part) -> {
                transfer(
                        balances,
                        "monthly-" + target.purpose() + "-" + target.accountId() + "-" + target.financingId(),
                        transferDate(month),
                        settings.mainAccountId(),
                        target.accountId(),
                        part);
                if (part > 0) {
                    result.put(target, Money.ofCents(part));
                }
            });
            return result;
        }

        /** Rule 5: the one-off from the source, yearly ones from savings first; the main account covers the rest. */
        private Extra pay(Balances balances, SetAside setAside, FinancingSchedule.Row row) {
            LocalDate date = row.dueDate();
            long fee = permille(row.payment().cents(), settings.feePermille());
            long open = row.payment().cents() + fee;
            long savings = settings.savingsAccountId();
            long fromSavings =
                    isOnce(date) ? 0 : take(balances, "extra", date, savings, open, floor(setAside, savings));
            open -= fromSavings;
            long source = choice.sourceAccountId();
            long fromSource = take(balances, "extra", date, source, open, floor(setAside, source));
            open -= fromSource;
            balances.move(settings.mainAccountId(), -open);
            book("extra", date, settings.mainAccountId(), -open);
            book("extra", date, situation.financing().accountId(), row.payment().cents());
            return new Extra(
                    row.dueDate(),
                    row.payment(),
                    Money.ofCents(fee),
                    Money.ofCents(fromSavings),
                    Money.ofCents(fromSource),
                    Money.ofCents(open));
        }

        private Point point(Balances balances, LocalDate date, long newLoan) {
            List<Money> each = situation.accounts().stream()
                    .map(a -> Money.ofCents(balances.of(a.id())))
                    .toList();
            Money tax = Money.ofCents(balances.gainsTax());
            Money debt = schedule.remainingOn(date);
            Money others = situation.otherDebts().apply(date);
            Money loan = Money.ofCents(newLoan);
            Money wealth = Money.sum(each).minus(tax).minus(debt).minus(others).minus(loan);
            return new Point(date, wealth, each, tax, debt, others, loan);
        }

        private NewLoan loan(long amount) {
            if (amount == 0) {
                return new NewLoan(Money.ZERO, Money.ZERO, Money.ZERO);
            }
            int months = settings.loanMonths();
            double rate = loanRate();
            double installment =
                    rate == 0 ? (double) amount / months : amount * rate / -Math.expm1(-months * Math.log1p(rate));
            long rounded = (long) Math.ceil(installment - 1e-6);
            return new NewLoan(
                    Money.ofCents(amount),
                    Money.ofCents(rounded),
                    Money.ofCents(
                            settings.loanPermille() == 0 ? 0 : Math.max(0, Math.round(installment * months) - amount)));
        }

        private Map<Target, Money> withStanding(YearMonth month, Map<Target, Money> routed) {
            Map<Target, Money> all = new TreeMap<>(Target.ORDER);
            all.putAll(routed);
            situation.transfers().stream()
                    .filter(t -> t.month().equals(month))
                    .forEach(t -> all.merge(Target.other(t.toAccountId()), t.amount(), Money::plus));
            return all;
        }

        /** Months with the same transfers in a row, the standing ones included. */
        private List<Phase> phases(Map<YearMonth, Map<Target, Money>> routed) {
            List<Phase> result = new ArrayList<>();
            routed.forEach((month, amounts) -> {
                Map<Target, Money> all = withStanding(month, amounts);
                Phase previous = result.isEmpty() ? null : result.getLast();
                if (previous != null && previous.amounts().equals(all)) {
                    result.set(result.size() - 1, new Phase(previous.from(), month, all));
                } else {
                    result.add(new Phase(month, month, all));
                }
            });
            return List.copyOf(result);
        }
    }

    private static long permille(long value, int permille) {
        return BigDecimal.valueOf(value)
                .multiply(BigDecimal.valueOf(permille))
                .divide(BigDecimal.valueOf(1000), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    /** What is saved up for one-off payments while a scenario runs; nothing for those that existing money pays. */
    private static final class SetAside {

        private final Map<OneOff, Long> amounts = new LinkedHashMap<>();
        private final Map<OneOff, Long> monthly = new HashMap<>();
        private final List<Saved> done = new ArrayList<>();
        private final List<OneOff> existing;
        private final long savingsAccount;

        /** An account of its own counts with what is there already; on a shared one nobody knows what it is for. */
        SetAside(List<OneOff> oneOffs, RepaymentSettings settings, Balances balances) {
            savingsAccount = settings.savingsAccountId();
            existing = oneOffs.stream().filter(OneOff::fromExisting).toList();
            for (OneOff oneOff : oneOffs) {
                if (!oneOff.fromExisting()) {
                    long account = account(oneOff);
                    boolean shared = account == savingsAccount || account == settings.reserveAccountId();
                    long there = shared ? 0 : balances.of(account) - total(account);
                    amounts.put(oneOff, Math.clamp(there, 0L, oneOff.amount().cents()));
                }
            }
        }

        long account(OneOff oneOff) {
            return oneOff.funding() == null ? savingsAccount : oneOff.funding().accountId();
        }

        /** On that account. */
        long total(long account) {
            return amounts.entrySet().stream()
                    .filter(e -> account(e.getKey()) == account)
                    .mapToLong(Map.Entry::getValue)
                    .sum();
        }

        long of(long financingId) {
            return amounts.entrySet().stream()
                    .filter(e -> e.getKey().financingId() == financingId)
                    .mapToLong(Map.Entry::getValue)
                    .sum();
        }

        List<Saved> saved() {
            List<Saved> result = new ArrayList<>(done);
            amounts.forEach((oneOff, amount) -> result.add(new Saved(oneOff, Money.ofCents(amount))));
            existing.stream()
                    .filter(o -> done.stream().noneMatch(d -> d.oneOff().equals(o)))
                    .forEach(o -> result.add(new Saved(o, Money.ZERO)));
            return List.copyOf(result);
        }

        /** What was saved up for it; it no longer counts from now on. */
        long remove(OneOff oneOff) {
            return amounts.remove(oneOff);
        }

        void done(OneOff oneOff, long amount) {
            done.add(new Saved(
                    oneOff, Money.ofCents(Math.min(amount, oneOff.amount().cents()))));
        }

        /**
         * Splits {@code rest}: the earliest due first, each the same whole-euro amount every month before the one it is
         * due in. The amount only changes if there was not enough for it.
         */
        Map<OneOff, Long> add(YearMonth month, long rest) {
            Map<OneOff, Long> result = new LinkedHashMap<>();
            for (Map.Entry<OneOff, Long> entry : amounts.entrySet()) {
                OneOff oneOff = entry.getKey();
                long months = ChronoUnit.MONTHS.between(month, YearMonth.from(oneOff.dueDate()));
                long missing = oneOff.amount().cents() - entry.getValue();
                long rate = missing <= 0
                        ? 0
                        : monthly.computeIfAbsent(oneOff, o -> Math.ceilDiv(missing, months * 100) * 100);
                long amount = Math.min(rest, rate);
                if (amount < rate) {
                    monthly.remove(oneOff);
                }
                rest -= amount;
                entry.setValue(entry.getValue() + amount);
                result.put(oneOff, amount);
            }
            return result;
        }
    }

    /** Balances in cents while a scenario runs. A depot also remembers what was paid in, for the tax on its gains. */
    private static final class Balances {

        private final Map<Long, Long> balance = new LinkedHashMap<>();
        private final Map<Long, Long> paidIn = new HashMap<>();
        private final Map<Long, AccountKind> kinds = new HashMap<>();
        private final double depotGrowth;
        private final double savingsGrowth;
        private final double tax;
        private long taxPaid;

        Balances(List<Account> accounts, RepaymentSettings settings) {
            for (Account account : accounts) {
                balance.put(account.id(), account.balance().cents());
                kinds.put(account.id(), account.kind());
                if (account.kind() == AccountKind.BROKERAGE) {
                    paidIn.put(account.id(), account.paidIn().cents());
                }
            }
            depotGrowth = monthly(settings.returnPermille());
            savingsGrowth = monthly(settings.savingsPermille());
            tax = settings.gainsTaxPermille() / 1000.0;
        }

        /** Effective monthly rate, as in {@link CompoundInterest}. */
        private static double monthly(int permille) {
            return Math.expm1(Math.log1p(permille / 1000.0) / 12);
        }

        long of(long account) {
            return balance.getOrDefault(account, 0L);
        }

        void grow() {
            balance.replaceAll((account, value) -> {
                double rate = switch (kinds.get(account)) {
                    case BROKERAGE -> depotGrowth;
                    case SAVINGS -> savingsGrowth;
                    case CHECKING, CASH -> 0;
                };
                return value <= 0 ? value : value + Math.round(value * rate);
            });
        }

        /** Money in or out; accounts that aren't included (e.g. business) are ignored. Selling costs the tax. */
        void move(long account, long amount) {
            if (!balance.containsKey(account) || amount == 0) {
                return;
            }
            if (kinds.get(account) != AccountKind.BROKERAGE) {
                balance.merge(account, amount, Long::sum);
            } else if (amount > 0) {
                balance.merge(account, amount, Long::sum);
                paidIn.merge(account, amount, Long::sum);
            } else {
                long open = -amount - take(account, -amount, 0);
                balance.merge(account, -open, Long::sum);
                paidIn.merge(account, -open, Long::sum);
            }
        }

        /** Takes up to {@code net}, leaving {@code floor}; returns what arrived after tax. */
        long take(long account, long net, long floor) {
            long available = of(account) - floor;
            if (net <= 0 || available <= 0) {
                return 0;
            }
            if (kinds.get(account) != AccountKind.BROKERAGE) {
                long taken = Math.min(net, available);
                balance.merge(account, -taken, Long::sum);
                return taken;
            }
            long value = of(account);
            double taxShare = Math.clamp(1 - (double) paidIn.get(account) / value, 0, 1) * tax;
            long gross = Math.min(available, (long) Math.ceil(net / (1 - taxShare) - 1e-6));
            long arrived = Math.min(net, Math.round(gross * (1 - taxShare)));
            taxPaid += gross - arrived;
            paidIn.merge(account, -Math.round((double) paidIn.get(account) * gross / value), Long::sum);
            balance.merge(account, -gross, Long::sum);
            return arrived;
        }

        /** What selling every depot now would cost. */
        long gainsTax() {
            long sum = 0;
            for (Map.Entry<Long, Long> entry : paidIn.entrySet()) {
                sum += Math.round(Math.max(0, of(entry.getKey()) - Math.max(0, entry.getValue())) * tax);
            }
            return sum;
        }

        Map<Long, Long> negative() {
            Map<Long, Long> result = new TreeMap<>();
            balance.forEach((account, value) -> {
                if (value < 0) {
                    result.put(account, value);
                }
            });
            return result;
        }
    }
}
