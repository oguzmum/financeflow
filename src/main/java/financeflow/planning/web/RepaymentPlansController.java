package financeflow.planning.web;

import financeflow.planning.RepaymentPlanService;
import financeflow.planning.domain.RepaymentPlan;
import financeflow.planning.domain.RepaymentScenarios;
import financeflow.planning.domain.RepaymentSettings;
import financeflow.shared.Money;
import generated.financeflow.api.RepaymentPlansApi;
import generated.financeflow.api.model.RepaymentAllocation;
import generated.financeflow.api.model.RepaymentChoice;
import generated.financeflow.api.model.RepaymentComparison;
import generated.financeflow.api.model.RepaymentComparisonInput;
import generated.financeflow.api.model.RepaymentCoursePoint;
import generated.financeflow.api.model.RepaymentExtraPayment;
import generated.financeflow.api.model.RepaymentOneOff;
import generated.financeflow.api.model.RepaymentOverdraft;
import generated.financeflow.api.model.RepaymentPhase;
import generated.financeflow.api.model.RepaymentPlanInput;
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

/** Repayment plans (WP-57, ADR-0015): assumptions, scenarios and one saved plan per financing. */
@RestController
@RequestMapping("/api")
class RepaymentPlansController implements RepaymentPlansApi {

    private final RepaymentPlanService plans;

    RepaymentPlansController(RepaymentPlanService plans) {
        this.plans = plans;
    }

    @Override
    public RepaymentSettingsView getRepaymentSettings() {
        RepaymentPlanService.Suggestion s = plans.suggestion();
        RepaymentSettingsView view = new RepaymentSettingsView(new RepaymentSuggestion()
                .mainAccountId(s.mainAccountId())
                .monthlyAmount(cents(s.monthlyAmount()))
                .reserveAccountId(s.reserveAccountId())
                .depotAccountId(s.depotAccountId())
                .sourceAccountId(s.sourceAccountId())
                .spendingAccountId(s.spendingAccountId()));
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
        plans.save(plan, toDomain(body.getSettings()));
        return toApi(plan);
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRepaymentPlan(Long financingId) {
        plans.delete(financingId);
    }

    @Override
    public RepaymentComparison compareRepaymentScenarios(Long financingId, RepaymentComparisonInput body) {
        RepaymentPlanService.Comparison comparison =
                plans.compare(financingId, toDomain(body.getSettings()), toDomain(body.getChoice()));
        RepaymentScenarios result = comparison.scenarios();
        return new RepaymentComparison(
                        result.horizon(),
                        kind(result.best()),
                        result.results().stream()
                                .map(RepaymentPlansController::toApi)
                                .toList(),
                        transfers(comparison.transfersToday()),
                        comparison.accountIds())
                .mainMonthly(cents(result.mainMonthly()));
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private static RepaymentScenario toApi(RepaymentScenarios.Result r) {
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
                                o.saved().cents()))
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
                        .toList());
    }

    private static List<RepaymentAllocation> allocations(RepaymentScenarios.Phase phase) {
        return phase.amounts().entrySet().stream()
                .map(e -> new RepaymentAllocation(
                                RepaymentTransferPurpose.fromValue(
                                        e.getKey().purpose().name().toLowerCase(Locale.ROOT)),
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
                        s.monthlyAmount().cents(),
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
                .firstAccountId(s.firstAccountId())
                .spendingAccountId(s.spendingAccountId())
                .firstMonth(s.firstMonth() == null ? null : s.firstMonth().toString());
    }

    private static RepaymentSettings toDomain(generated.financeflow.api.model.RepaymentSettings s) {
        return new RepaymentSettings(
                s.getMainAccountId(),
                Money.ofCents(s.getMonthlyAmount()),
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

    private static RepaymentScenarioKind kind(RepaymentPlan.Scenario scenario) {
        return RepaymentScenarioKind.fromValue(scenario.name().toLowerCase(Locale.ROOT));
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }
}
