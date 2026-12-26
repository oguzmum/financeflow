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

    /** Another private financing that is due in one payment; money is set aside for it. */
    public record OneOff(long financingId, String name, LocalDate dueDate, Money amount, long accountId) {}

    /** @param saved at most the amount; the rest comes from its account */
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
     */
    public record Situation(
            LocalDate today,
            List<Account> accounts,
            List<Projection.Movement> movements,
            List<Transfer> transfers,
            List<OneOff> oneOffs,
            Function<LocalDate, Money> otherDebts,
            Financing financing,
            Map<StoredPayment.Key, StoredPayment> stored) {}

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
            Money mainMonthly) {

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
                    mainMonthly);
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
            long all = settings.monthlyAmount().cents();
            YearMonth from = YearMonth.from(situation.today());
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
            SetAside setAside = new SetAside(situation.oneOffs());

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

            for (YearMonth month = current; !month.isAfter(until); month = month.plusMonths(1)) {
                boolean full = month.isAfter(current);
                boolean after = month.isAfter(last);
                if (full) {
                    mainBefore = mainBefore == null ? (Long) balances.of(main) : mainBefore;
                    balances.grow();
                }
                setAside.release(month, balances, settings.savingsAccountId());
                for (Projection.Movement movement : movements.getOrDefault(month, List.of())) {
                    balances.move(movement.accountId(), movement.amount().cents());
                }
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
                if (before > paid) { // rule 6: an installment that is no longer due
                    balances.move(payer, paid - before);
                    balances.move(settings.savingsAccountId(), before - paid);
                }
                spend(balances, month, pocketMoney);
                if (full) {
                    // nothing left to save for once the last payment is made
                    routed.put(
                            month,
                            route(
                                    balances,
                                    setAside,
                                    month,
                                    after
                                            ? settings.savingsShare().cents()
                                            : rates.floorEntry(month).getValue(),
                                    after));
                }
                if (after) {
                    long owed = openLoan + Math.round(openLoan * loanRate());
                    long own = loan(newLoan).installment().cents();
                    long payment = Math.min(owed, own);
                    openLoan = owed - payment;
                    balances.move(payer, -payment);
                    invest(balances, routed.get(month), installment - own);
                }

                long floor = floor(setAside);
                for (FinancingSchedule.Row row : due(schedule, month)) {
                    if (row.kind() == PaymentKind.EXTRA && planned.contains(row.dueDate())) {
                        extras.add(pay(balances, row, floor));
                    } else if (row.balloon()) {
                        finalPayment = row.payment().cents();
                        newLoan = finalPayment - balances.take(settings.savingsAccountId(), finalPayment, floor);
                        openLoan = newLoan;
                    }
                }

                YearMonth now = month;
                balances.negative()
                        .forEach((account, balance) ->
                                overdrafts.putIfAbsent(account, new Overdraft(account, now, Money.ofCents(balance))));
                LocalDate monthEnd = month.atEndOfMonth();
                if (monthEnd.isAfter(situation.today())) { // otherwise it is the first point again
                    course.add(point(balances, monthEnd, openLoan));
                }
                long months = ChronoUnit.MONTHS.between(current, month);
                if (full && months <= MAIN_MONTHS && month.isBefore(last)) {
                    mainMonthly = Money.ofCents(Math.round((double) (balances.of(main) - mainBefore) / months));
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
                    mainMonthly);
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

        /** What must stay on the savings account: the reserve, if it is there too, and what is set aside. */
        private long floor(SetAside setAside) {
            return setAside.total()
                    + (settings.reserveAccountId() == settings.savingsAccountId()
                            ? settings.reserveTarget().cents()
                            : 0);
        }

        private void invest(Balances balances, Map<Target, Money> transfers, long amount) {
            if (amount > 0) {
                balances.move(settings.mainAccountId(), -amount);
                balances.move(settings.depotAccountId(), amount);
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
                Balances balances, SetAside setAside, YearMonth month, long toSavings, boolean after) {
            Map<Target, Long> amounts = new LinkedHashMap<>();
            long rest = settings.monthlyAmount().cents();
            if (month.equals(settings.firstMonth())) {
                amounts.put(new Target(Purpose.FIRST, settings.firstAccountId(), null), rest);
            } else {
                long there = balances.of(settings.reserveAccountId())
                        - (settings.reserveAccountId() == settings.savingsAccountId() ? setAside.total() : 0);
                long reserve = Math.clamp(settings.reserveTarget().cents() - there, 0, rest);
                amounts.put(new Target(Purpose.RESERVE, settings.reserveAccountId(), null), reserve);
                rest -= reserve;
                for (Map.Entry<OneOff, Long> entry : setAside.add(month, rest).entrySet()) {
                    amounts.put(
                            new Target(
                                    Purpose.ONE_OFF,
                                    settings.savingsAccountId(),
                                    entry.getKey().financingId()),
                            entry.getValue());
                    rest -= entry.getValue();
                }
                long savings = Math.min(rest, toSavings);
                boolean forFinancing = !after && (base.balloon().isPresent() || scenario == Scenario.YEARLY);
                amounts.put(
                        forFinancing
                                ? new Target(
                                        Purpose.FINANCING,
                                        settings.savingsAccountId(),
                                        situation.financing().id())
                                : Target.other(settings.savingsAccountId()),
                        savings);
                amounts.put(Target.other(settings.depotAccountId()), rest - savings);
            }
            Map<Target, Money> result = new TreeMap<>(Target.ORDER);
            amounts.forEach((target, amount) -> {
                balances.move(settings.mainAccountId(), -amount);
                balances.move(target.accountId(), amount);
                if (amount > 0) {
                    result.put(target, Money.ofCents(amount));
                }
            });
            return result;
        }

        /** Rule 5: the one-off from the source, yearly ones from savings first; the main account covers the rest. */
        private Extra pay(Balances balances, FinancingSchedule.Row row, long floor) {
            long fee = permille(row.payment().cents(), settings.feePermille());
            long open = row.payment().cents() + fee;
            long fromSavings = isOnce(row.dueDate()) ? 0 : balances.take(settings.savingsAccountId(), open, floor);
            open -= fromSavings;
            long source = choice.sourceAccountId();
            long fromSource = balances.take(source, open, source == settings.savingsAccountId() ? floor : 0);
            open -= fromSource;
            balances.move(settings.mainAccountId(), -open);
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

        /** Months with the same transfers in a row, the standing ones included. */
        private List<Phase> phases(Map<YearMonth, Map<Target, Money>> routed) {
            List<Phase> result = new ArrayList<>();
            routed.forEach((month, amounts) -> {
                Map<Target, Money> all = new TreeMap<>(Target.ORDER);
                all.putAll(amounts);
                situation.transfers().stream()
                        .filter(t -> t.month().equals(month))
                        .forEach(t -> all.merge(Target.other(t.toAccountId()), t.amount(), Money::plus));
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

    /** What lies on the savings account for one-off payments while a scenario runs. */
    private static final class SetAside {

        private final Map<OneOff, Long> amounts = new LinkedHashMap<>();
        private final Map<OneOff, Long> monthly = new HashMap<>();
        private final List<Saved> done = new ArrayList<>();

        SetAside(List<OneOff> oneOffs) {
            oneOffs.forEach(o -> amounts.put(o, 0L));
        }

        long total() {
            return amounts.values().stream().mapToLong(Long::longValue).sum();
        }

        List<Saved> saved() {
            List<Saved> result = new ArrayList<>(done);
            amounts.forEach((oneOff, amount) -> result.add(new Saved(oneOff, Money.ofCents(amount))));
            return List.copyOf(result);
        }

        /** Moves the money for what is due this month to the account that pays it. */
        void release(YearMonth month, Balances balances, long savingsAccount) {
            amounts.entrySet().removeIf(entry -> {
                OneOff oneOff = entry.getKey();
                if (YearMonth.from(oneOff.dueDate()).isAfter(month)) {
                    return false;
                }
                balances.move(savingsAccount, -entry.getValue());
                balances.move(oneOff.accountId(), entry.getValue());
                done.add(new Saved(
                        oneOff,
                        Money.ofCents(Math.min(entry.getValue(), oneOff.amount().cents()))));
                return true;
            });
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
