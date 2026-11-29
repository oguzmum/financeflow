package financeflow.planning.web;

import financeflow.planning.SavingsPlanService;
import financeflow.planning.domain.CompoundInterest;
import financeflow.planning.domain.EtfStatus;
import financeflow.planning.domain.SavingsPlan;
import financeflow.planning.domain.SavingsPlanEtf;
import financeflow.shared.Money;
import generated.financeflow.api.SavingsPlanApi;
import generated.financeflow.api.model.AllocationItem;
import generated.financeflow.api.model.CompoundResult;
import generated.financeflow.api.model.CompoundValue;
import generated.financeflow.api.model.SavingsPlanAllocation;
import generated.financeflow.api.model.SavingsPlanUpdate;
import generated.financeflow.api.model.SavingsRateSource;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Savings plan (WP-46, FR-ETF-1…3): the stored ETF list, the split of the savings rate and compound interest. */
@RestController
@RequestMapping("/api")
class SavingsPlanController implements SavingsPlanApi {

    private final SavingsPlanService service;

    SavingsPlanController(SavingsPlanService service) {
        this.service = service;
    }

    @Override
    public generated.financeflow.api.model.SavingsPlan getSavingsPlan() {
        return toApi(service.overview());
    }

    @Override
    public generated.financeflow.api.model.SavingsPlan replaceSavingsPlan(SavingsPlanUpdate body) {
        List<SavingsPlanEtf> etfs = body.getEtfs().stream()
                .map(e -> new SavingsPlanEtf(
                        e.getId(),
                        e.getName(),
                        e.getIsin(),
                        e.getStatus() == null
                                ? null
                                : EtfStatus.valueOf(e.getStatus().name()),
                        e.getTargetPermille() == null ? 0 : e.getTargetPermille(),
                        e.getNote()))
                .toList();
        service.replace(etfs);
        return toApi(service.overview());
    }

    @Override
    public SavingsPlanAllocation getSavingsPlanAllocation(Long rate) {
        SavingsPlanService.Allocation allocation = service.allocation(Money.ofCents(rate));
        List<AllocationItem> items = IntStream.range(0, allocation.etfs().size())
                .mapToObj(i -> {
                    SavingsPlanEtf etf = allocation.etfs().get(i);
                    return new AllocationItem(
                            etf.id(),
                            etf.name(),
                            etf.targetPermille(),
                            allocation.amounts().get(i).cents());
                })
                .toList();
        return new SavingsPlanAllocation(
                rate, items, Money.sum(allocation.amounts()).cents());
    }

    @Override
    public generated.financeflow.api.model.CompoundInterest getCompoundInterest(
            Long start, Integer returnPermille, List<Long> rates) {
        List<CompoundInterest> results = service.compound(
                Money.ofCents(start),
                returnPermille,
                rates.stream().map(Money::ofCents).toList());
        return new generated.financeflow.api.model.CompoundInterest(
                start,
                returnPermille,
                results.stream().map(SavingsPlanController::toApi).toList());
    }

    private static CompoundResult toApi(CompoundInterest result) {
        List<CompoundValue> horizons = CompoundInterest.HORIZONS.stream()
                .map(years -> toApi(result.atYear(years)))
                .toList();
        List<CompoundValue> yearly = new ArrayList<>();
        result.yearly().forEach(y -> yearly.add(toApi(y)));
        return new CompoundResult(result.rate().cents(), horizons, yearly);
    }

    private static CompoundValue toApi(CompoundInterest.YearValue value) {
        return new CompoundValue(
                value.year(),
                value.value().cents(),
                value.paidIn().cents(),
                value.gain().cents());
    }

    private static generated.financeflow.api.model.SavingsPlan toApi(SavingsPlanService.Overview overview) {
        generated.financeflow.api.model.SavingsPlan plan = new generated.financeflow.api.model.SavingsPlan(
                overview.etfs().stream().map(etf -> toApi(etf, overview)).toList(),
                SavingsPlan.sumPermille(overview.etfs()),
                overview.savingsRate().sources().stream()
                        .map(s -> new SavingsRateSource(
                                s.order().id(), s.order().name(), s.amount().cents()))
                        .toList(),
                overview.savingsRate().ignoredNonMonthly(),
                overview.startCapital().cents());
        overview.savingsRate().amount().ifPresent(amount -> plan.setSavingsRateDefault(amount.cents()));
        plan.setStartCapitalAsOf(overview.startCapitalAsOf());
        plan.setActualAsOf(overview.actual().asOf());
        return plan;
    }

    private static generated.financeflow.api.model.SavingsPlanEtf toApi(
            SavingsPlanEtf etf, SavingsPlanService.Overview overview) {
        generated.financeflow.api.model.SavingsPlanEtf api = new generated.financeflow.api.model.SavingsPlanEtf()
                .id(etf.id())
                .name(etf.name())
                .status(generated.financeflow.api.model.EtfStatus.valueOf(
                        etf.status().name()))
                .targetPermille(etf.targetPermille())
                .linkedPositions(overview.linkedPositions().getOrDefault(etf.id(), 0));
        api.setIsin(etf.isin());
        api.setNote(etf.note());
        Integer actual = overview.actual().permilleByEtf().get(etf.id());
        if (actual == null && overview.actual().asOf() != null && api.getLinkedPositions() > 0) {
            actual = 0; // linked, but not in the latest valuations: nothing held
        }
        api.setActualPermille(actual);
        return api;
    }
}
