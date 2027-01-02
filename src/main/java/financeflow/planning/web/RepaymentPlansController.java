package financeflow.planning.web;

import financeflow.planning.PlanningClock;
import financeflow.planning.RepaymentPlanService;
import financeflow.planning.domain.FinancingRuleViolation;
import financeflow.planning.domain.RepaymentFunding;
import financeflow.planning.domain.RepaymentPlan;
import financeflow.planning.domain.RepaymentScenarios;
import financeflow.planning.domain.RepaymentSettings;
import financeflow.shared.Money;
import generated.financeflow.api.RepaymentPlansApi;
import generated.financeflow.api.model.ActiveRepaymentPlan;
import generated.financeflow.api.model.ActiveRepaymentPlanView;
import generated.financeflow.api.model.RepaymentAllocation;
import generated.financeflow.api.model.RepaymentChoice;
import generated.financeflow.api.model.RepaymentComparison;
import generated.financeflow.api.model.RepaymentComparisonInput;
import generated.financeflow.api.model.RepaymentCoursePoint;
import generated.financeflow.api.model.RepaymentExtraPayment;
import generated.financeflow.api.model.RepaymentFundingKind;
import generated.financeflow.api.model.RepaymentMonth;
import generated.financeflow.api.model.RepaymentOneOff;
import generated.financeflow.api.model.RepaymentOverdraft;
import generated.financeflow.api.model.RepaymentPhase;
import generated.financeflow.api.model.RepaymentPlanInput;
import generated.financeflow.api.model.RepaymentPot;
import generated.financeflow.api.model.RepaymentScenario;
import generated.financeflow.api.model.RepaymentScenarioKind;
import generated.financeflow.api.model.RepaymentSettingsView;
import generated.financeflow.api.model.RepaymentSuggestion;
import generated.financeflow.api.model.RepaymentTransfer;
import generated.financeflow.api.model.RepaymentTransferPurpose;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Repayment plans (WP-57, ADR-0015): assumptions, scenarios and the plan in force (WP-59). */
@RestController
@RequestMapping("/api")
class RepaymentPlansController implements RepaymentPlansApi {

    private final RepaymentPlanService plans;
    private final PlanningClock clock;

    RepaymentPlansController(RepaymentPlanService plans, PlanningClock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    @Override
    public RepaymentSettingsView getRepaymentSettings() {
        RepaymentPlanService.Suggestion s = plans.suggestion();
        RepaymentSettingsView view = new RepaymentSettingsView(
                new RepaymentSuggestion()
                        .mainAccountId(s.mainAccountId())
                        .monthlyAmount(cents(s.monthlyAmount()))
                        .reserveAccountId(s.reserveAccountId())
                        .depotAccountId(s.depotAccountId())
                        .sourceAccountId(s.sourceAccountId())
                        .spendingAccountId(s.spendingAccountId()),
                fundings(plans.fundings()));
        plans.settings().ifPresent(saved -> view.setSettings(toApi(saved)));
        return view;
    }

    @Override
    public RepaymentSettingsView saveRepaymentSettings(generated.financeflow.api.model.RepaymentSettings body) {
        plans.saveSettings(toDomain(body));
        return getRepaymentSettings();
    }

    @Override
    public List<generated.financeflow.api.model.RepaymentPlan> listRepaymentPlans() {
        return plans.list().stream().map(RepaymentPlansController::toApi).toList();
    }

    @Override
    public generated.financeflow.api.model.RepaymentPlan saveRepaymentPlan(Long financingId, RepaymentPlanInput body) {
        RepaymentPlan plan = new RepaymentPlan(
                financingId,
                RepaymentPlan.Scenario.valueOf(body.getScenario().getValue().toUpperCase(Locale.ROOT)),
                toDomain(body.getChoice()));
        plans.save(plan, toDomain(body.getSettings()), toDomain(body.getFundings()));
        return toApi(plan);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRepaymentPlan(Long financingId) {
        plans.delete(financingId);
    }

    @Override
    public RepaymentComparison compareRepaymentScenarios(Long financingId, RepaymentComparisonInput body) {
        RepaymentPlanService.Comparison comparison = plans.compare(
                financingId, toDomain(body.getSettings()), toDomain(body.getChoice()), toDomain(body.getFundings()));
        RepaymentScenarios result = comparison.scenarios();
        return new RepaymentComparison(
                        result.horizon(),
                        kind(result.best()),
                        result.results().stream()
                                .map(r -> toApi(r, body.getSettings().getSavingsAccountId()))
                                .toList(),
                        transfers(comparison.transfersToday()),
                        comparison.accountIds())
                .mainMonthly(cents(result.mainMonthly()));
    }

    @Override
    public ActiveRepaymentPlanView getActiveRepaymentPlan() {
        ActiveRepaymentPlanView view = new ActiveRepaymentPlanView();
        try {
            plans.active(clock.today())
                    .ifPresent(a -> view.setActive(new ActiveRepaymentPlan(
                            toApi(a.plan()),
                            toApi(a.settings()),
                            fundings(a.fundings()),
                            toApi(a.result(), a.settings().savingsAccountId()),
                            transfers(a.transfersToday()),
                            a.accountIds())));
        } catch (FinancingRuleViolation e) {
            view.setProblem(e.getMessage());
        }
        return view;
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private static RepaymentFundingKind fundingKind(RepaymentFunding funding) {
        return funding == null
                ? RepaymentFundingKind.SAVE
                : RepaymentFundingKind.fromValue(funding.kind().name().toLowerCase(Locale.ROOT));
    }

    private static List<generated.financeflow.api.model.RepaymentFunding> fundings(List<RepaymentFunding> fundings) {
        return fundings.stream()
                .map(f -> new generated.financeflow.api.model.RepaymentFunding(
                        f.financingId(), fundingKind(f), f.accountId()))
                .toList();
    }

    /** {@code null} = leave the saved ones as they are. */
    private static List<RepaymentFunding> toDomain(List<generated.financeflow.api.model.RepaymentFunding> fundings) {
        return fundings == null
                ? null
                : fundings.stream()
                        .map(f -> new RepaymentFunding(
                                f.getFinancingId(),
                                RepaymentFunding.Kind.valueOf(
                                        f.getKind().getValue().toUpperCase(Locale.ROOT)),
                                f.getAccountId()))
                        .toList();
    }

    private static RepaymentScenario toApi(RepaymentScenarios.Result r, long savingsAccountId) {
        return new RepaymentScenario(
                kind(r.scenario()),
                r.wealth().cents(),
                r.differenceToBest().cents(),
                r.closeToBest(),
                r.finalPayment().cents(),
                r.newLoan().amount().cents(),
                r.newLoan().installment().cents(),
                r.newLoan().interest().cents(),
                r.interest().cents(),
                r.fees().cents(),
                r.saleTax().cents(),
                r.savingsMonthly().cents(),
                r.payoffDate(),
                r.extraPayments().stream()
                        .map(e -> new RepaymentExtraPayment(
                                e.date(),
                                e.amount().cents(),
                                e.fee().cents(),
                                e.fromSavings().cents(),
                                e.fromSource().cents(),
                                e.fromMain().cents()))
                        .toList(),
                r.phases().stream()
                        .map(p -> new RepaymentPhase(p.from().atDay(1), p.to().atEndOfMonth(), allocations(p)))
                        .toList(),
                r.saved().stream()
                        .map(o -> new RepaymentOneOff(
                                o.oneOff().financingId(),
                                o.oneOff().name(),
                                o.oneOff().dueDate(),
                                o.oneOff().amount().cents(),
                                o.saved().cents(),
                                fundingKind(o.oneOff().funding()),
                                o.oneOff().funding() == null
                                        ? savingsAccountId
                                        : o.oneOff().funding().accountId()))
                        .toList(),
                r.overdrafts().stream()
                        .map(o -> new RepaymentOverdraft(
                                o.accountId(),
                                o.month().atEndOfMonth(),
                                o.balance().cents()))
                        .toList(),
                r.course().stream()
                        .map(p -> new RepaymentCoursePoint(
                                p.date(),
                                p.wealth().cents(),
                                p.balances().stream().map(Money::cents).toList(),
                                p.gainsTax().cents(),
                                p.debt().cents(),
                                p.otherDebts().cents(),
                                p.newLoan().cents()))
                        .toList(),
                r.months().stream()
                        .map(m -> new RepaymentMonth(
                                m.month().atDay(1),
                                m.pots().stream()
                                        .map(RepaymentPlansController::toApi)
                                        .toList(),
                                m.left().cents(),
                                m.annualCosts().cents()))
                        .toList());
    }

    private static RepaymentPot toApi(RepaymentScenarios.Pot pot) {
        return new RepaymentPot(
                        purpose(pot.target()),
                        pot.target().accountId(),
                        pot.amount().cents(),
                        pot.balance().cents())
                .financingId(pot.target().financingId());
    }

    private static RepaymentTransferPurpose purpose(RepaymentScenarios.Target target) {
        return RepaymentTransferPurpose.fromValue(target.purpose().name().toLowerCase(Locale.ROOT));
    }

    private static List<RepaymentAllocation> allocations(RepaymentScenarios.Phase phase) {
        return phase.amounts().entrySet().stream()
                .map(e -> new RepaymentAllocation(
                                purpose(e.getKey()),
                                e.getKey().accountId(),
                                e.getValue().cents())
                        .financingId(e.getKey().financingId()))
                .toList();
    }

    private static List<RepaymentTransfer> transfers(Map<Long, Money> amounts) {
        return amounts.entrySet().stream()
                .map(e -> new RepaymentTransfer(e.getKey(), e.getValue().cents()))
                .toList();
    }

    private static generated.financeflow.api.model.RepaymentPlan toApi(RepaymentPlan plan) {
        RepaymentPlan.Choice c = plan.choice();
        return new generated.financeflow.api.model.RepaymentPlan(
                plan.financingId(),
                kind(plan.scenario()),
                new RepaymentChoice(c.onceAmount().cents(), c.yearlyAmount().cents())
                        .sourceAccountId(c.sourceAccountId())
                        .onceDate(c.onceDate())
                        .savingsMonthly(cents(c.savingsMonthly())));
    }

    private static RepaymentPlan.Choice toDomain(RepaymentChoice c) {
        return new RepaymentPlan.Choice(
                c.getSourceAccountId(),
                Money.ofCents(c.getOnceAmount()),
                c.getOnceDate(),
                Money.ofCents(c.getYearlyAmount()),
                c.getSavingsMonthly() == null ? null : Money.ofCents(c.getSavingsMonthly()));
    }

    private static generated.financeflow.api.model.RepaymentSettings toApi(RepaymentSettings s) {
        return new generated.financeflow.api.model.RepaymentSettings(
                        s.mainAccountId(),
                        s.reserveAccountId(),
                        s.reserveTarget().cents(),
                        s.savingsAccountId(),
                        s.depotAccountId(),
                        s.savingsShare().cents(),
                        s.livingCosts().cents(),
                        s.returnPermille(),
                        s.gainsTaxPermille(),
                        s.savingsPermille(),
                        s.feePermille(),
                        s.loanPermille(),
                        s.loanMonths())
                .monthlyAmount(cents(s.monthlyAmount()))
                .buffer(s.buffer().cents())
                .firstAccountId(s.firstAccountId())
                .spendingAccountId(s.spendingAccountId())
                .firstMonth(s.firstMonth() == null ? null : s.firstMonth().toString());
    }

    private static RepaymentSettings toDomain(generated.financeflow.api.model.RepaymentSettings s) {
        return new RepaymentSettings(
                s.getMainAccountId(),
                s.getMonthlyAmount() == null ? null : Money.ofCents(s.getMonthlyAmount()),
                s.getBuffer() == null ? Money.ZERO : Money.ofCents(s.getBuffer()),
                s.getFirstAccountId(),
                s.getFirstMonth() == null ? null : YearMonth.parse(s.getFirstMonth()),
                s.getReserveAccountId(),
                Money.ofCents(s.getReserveTarget()),
                s.getSavingsAccountId(),
                s.getDepotAccountId(),
                Money.ofCents(s.getSavingsShare()),
                Money.ofCents(s.getLivingCosts()),
                s.getSpendingAccountId(),
                s.getReturnPermille(),
                s.getGainsTaxPermille(),
                s.getSavingsPermille(),
                s.getFeePermille(),
                s.getLoanPermille(),
                s.getLoanMonths());
    }

    static RepaymentScenarioKind kind(RepaymentPlan.Scenario scenario) {
        return RepaymentScenarioKind.fromValue(scenario.name().toLowerCase(Locale.ROOT));
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }
}
