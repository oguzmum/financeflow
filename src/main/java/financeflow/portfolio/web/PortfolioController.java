package financeflow.portfolio.web;

import financeflow.ledger.domain.AccountScope;
import financeflow.portfolio.PortfolioService;
import financeflow.portfolio.domain.MarketValue;
import financeflow.portfolio.domain.Position;
import financeflow.portfolio.domain.ValuationAnalysis;
import financeflow.shared.Money;
import generated.financeflow.api.PortfolioApi;
import generated.financeflow.api.model.AccountRef;
import generated.financeflow.api.model.HoldingDraftLine;
import generated.financeflow.api.model.HoldingLineStatus;
import generated.financeflow.api.model.HoldingPosition;
import generated.financeflow.api.model.HoldingPositionList;
import generated.financeflow.api.model.HoldingPositionsUpdate;
import generated.financeflow.api.model.HoldingValuation;
import generated.financeflow.api.model.HoldingValuationDraft;
import generated.financeflow.api.model.HoldingValuationInput;
import generated.financeflow.api.model.HoldingValuationLine;
import generated.financeflow.api.model.MarketValueBasis;
import generated.financeflow.api.model.Portfolio;
import generated.financeflow.api.model.PortfolioDepot;
import generated.financeflow.api.model.Scope;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Depot page (WP-49, FR-ACC-4): positions, valuations and market value, mapped onto the contract. */
@RestController
@RequestMapping("/api")
class PortfolioController implements PortfolioApi {

    private final PortfolioService service;

    PortfolioController(PortfolioService service) {
        this.service = service;
    }

    @Override
    public Portfolio getPortfolio(Scope scope) {
        AccountScope s = AccountScope.valueOf(scope.getValue().toUpperCase(Locale.ROOT));
        return new Portfolio()
                .scope(scope)
                .depots(service.overview(s).stream()
                        .map(PortfolioController::depot)
                        .toList());
    }

    @Override
    public HoldingPositionList getHoldingPositions(Long accountId) {
        return positions(service.positions(accountId));
    }

    @Override
    public HoldingPositionList replaceHoldingPositions(Long accountId, HoldingPositionsUpdate body) {
        List<Position> positions = body.getPositions().stream()
                .map(p -> new Position(
                        p.getId(),
                        p.getName(),
                        p.getIsin(),
                        p.getSavingsPlanEtfId(),
                        Boolean.TRUE.equals(p.getArchived())))
                .toList();
        return positions(service.replacePositions(accountId, positions));
    }

    @Override
    public List<HoldingValuation> listHoldingValuations(Long accountId) {
        Map<Long, Position> positions = byId(service.positions(accountId));
        return service.valuations(accountId).stream()
                .map(v -> valuation(v, positions))
                .toList();
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public HoldingValuation createHoldingValuation(Long accountId, HoldingValuationInput body) {
        PortfolioService.ValuationView view = service.create(accountId, input(body));
        return valuation(view, byId(service.positions(accountId)));
    }

    @Override
    public HoldingValuationDraft getHoldingValuationDraft(Long accountId, LocalDate date) {
        PortfolioService.Draft draft = service.draft(accountId, date);
        HoldingValuationDraft body = new HoldingValuationDraft()
                .accountId(draft.accountId())
                .date(draft.date())
                .existingValuationId(draft.existingId())
                .bookedBalance(draft.booked().cents())
                .cash(draft.cash().cents())
                .lines(draft.lines().stream()
                        .map(l -> new HoldingDraftLine()
                                .positionId(l.position().id())
                                .name(l.position().name())
                                .isin(l.position().isin())
                                .savingsPlanEtfId(l.position().savingsPlanEtfId())
                                .archived(l.position().archived())
                                .value(l.value().cents())
                                .units(l.units())
                                .inPrevious(l.inPrevious()))
                        .toList());
        if (draft.previous() != null) {
            body.previousDate(draft.previous().date())
                    .previousMarketValue(draft.previous().marketValue().cents());
        }
        return body;
    }

    @Override
    public HoldingValuation getHoldingValuation(Long valuationId) {
        PortfolioService.ValuationView view = service.valuation(valuationId);
        return valuation(view, byId(service.positions(view.valuation().accountId())));
    }

    @Override
    public HoldingValuation updateHoldingValuation(Long valuationId, HoldingValuationInput body) {
        PortfolioService.ValuationView view = service.update(valuationId, input(body));
        return valuation(view, byId(service.positions(view.valuation().accountId())));
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteHoldingValuation(Long valuationId) {
        service.delete(valuationId);
    }

    // --- mapping -----------------------------------------------------------------------------------------------------

    private static PortfolioService.ValuationInput input(HoldingValuationInput body) {
        return new PortfolioService.ValuationInput(
                body.getDate(),
                body.getCash() == null ? Money.ZERO : Money.ofCents(body.getCash()),
                body.getNote(),
                body.getLines() == null
                        ? List.of()
                        : body.getLines().stream()
                                .map(l -> new PortfolioService.LineInput(
                                        l.getPositionId(),
                                        l.getName(),
                                        l.getIsin(),
                                        l.getValue() == null ? null : Money.ofCents(l.getValue()),
                                        l.getUnits()))
                                .toList());
    }

    private static PortfolioDepot depot(PortfolioService.Depot d) {
        MarketValue today = d.today();
        Map<Long, Position> positions = byId(d.positions());
        PortfolioDepot depot = new PortfolioDepot()
                .account(new AccountRef(d.account().id(), d.account().name()))
                .closedOn(d.account().closedOn())
                .bookedBalance(today.booked().cents())
                .marketValue(today.value().cents())
                .basis(today.fromValuation() ? MarketValueBasis.VALUATION : MarketValueBasis.BOOKED)
                .asOf(today.asOf())
                .carriedForward(today.carriedForward())
                .flowsSinceValuation(today.flowsSinceValuation().cents())
                .gain(today.gain().cents())
                .gainPermille(today.gainPermille())
                .valuationCount(d.valuations())
                .positions(d.positions().stream()
                        .map(PortfolioController::position)
                        .toList());
        if (d.latest() != null) {
            depot.latest(valuation(d.latest(), positions));
        }
        return depot;
    }

    private static HoldingValuation valuation(PortfolioService.ValuationView view, Map<Long, Position> positions) {
        MarketValue at = view.atDate();
        return new HoldingValuation()
                .id(view.valuation().id())
                .accountId(view.valuation().accountId())
                .date(view.valuation().date())
                .cash(view.valuation().cash().cents())
                .note(view.valuation().note())
                .marketValue(view.valuation().marketValue().cents())
                .bookedBalance(at.booked().cents())
                .gain(view.valuation().marketValue().minus(at.booked()).cents())
                .gainPermille(
                        MarketValue.permille(view.valuation().marketValue().minus(at.booked()), at.booked()))
                .previousDate(view.previousDate())
                .lines(view.lines().stream().map(l -> line(l, positions)).toList());
    }

    private static HoldingValuationLine line(ValuationAnalysis.Line l, Map<Long, Position> positions) {
        Position p = positions.get(l.positionId());
        return new HoldingValuationLine()
                .positionId(l.positionId())
                .name(p == null ? "?" : p.name())
                .isin(p == null ? null : p.isin())
                .savingsPlanEtfId(p == null ? null : p.savingsPlanEtfId())
                .archived(p != null && p.archived())
                .value(l.value().cents())
                .units(l.units())
                .pricePerUnit(l.price())
                .sharePermille(l.sharePermille())
                .change(l.change() == null ? null : l.change().cents())
                .changePermille(l.changePermille())
                .status(HoldingLineStatus.fromValue(l.status().name().toLowerCase(Locale.ROOT)));
    }

    private static HoldingPositionList positions(List<Position> positions) {
        return new HoldingPositionList()
                .positions(positions.stream().map(PortfolioController::position).toList());
    }

    private static HoldingPosition position(Position p) {
        return new HoldingPosition()
                .id(p.id())
                .name(p.name())
                .isin(p.isin())
                .savingsPlanEtfId(p.savingsPlanEtfId())
                .archived(p.archived());
    }

    private static Map<Long, Position> byId(List<Position> positions) {
        return positions.stream().collect(Collectors.toMap(Position::id, Function.identity()));
    }
}
