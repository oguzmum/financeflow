package financeflow.planning.web;

import financeflow.planning.CarCostService;
import financeflow.planning.CarCostService.CostedCar;
import financeflow.planning.domain.CarAcquisition;
import financeflow.planning.domain.CarCandidate;
import financeflow.planning.domain.CarCost;
import financeflow.planning.domain.CarCustomField;
import financeflow.planning.domain.CarSettings;
import financeflow.shared.Money;
import generated.financeflow.api.CarCostsApi;
import generated.financeflow.api.model.CarAcquisitionKind;
import generated.financeflow.api.model.CarBody;
import generated.financeflow.api.model.CarBreakdownKind;
import generated.financeflow.api.model.CarBreakdownLine;
import generated.financeflow.api.model.CarCandidateInput;
import generated.financeflow.api.model.CarComparison;
import generated.financeflow.api.model.CarComparisonEntry;
import generated.financeflow.api.model.CarCondition;
import generated.financeflow.api.model.CarCostDetails;
import generated.financeflow.api.model.CarCostItem;
import generated.financeflow.api.model.CarCostPreview;
import generated.financeflow.api.model.CarCostSettings;
import generated.financeflow.api.model.CarCustomFieldInput;
import generated.financeflow.api.model.CarCustomFieldKind;
import generated.financeflow.api.model.CarCustomFieldList;
import generated.financeflow.api.model.CarCustomFieldsUpdate;
import generated.financeflow.api.model.CarCustomValue;
import generated.financeflow.api.model.CarDrive;
import generated.financeflow.api.model.CarKeyFigures;
import generated.financeflow.api.model.CarOneOff;
import generated.financeflow.api.model.CarOneOffKind;
import generated.financeflow.api.model.CarStandardAcquisition;
import generated.financeflow.api.model.CarTransmission;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Car cost calculator (WP-47, FR-CAR-1…3): settings, custom fields, candidate cars, comparison and preview. */
@RestController
@RequestMapping("/api")
class CarCostsController implements CarCostsApi {

    private final CarCostService service;

    CarCostsController(CarCostService service) {
        this.service = service;
    }

    // --- settings ----------------------------------------------------------------------------------------------------

    @Override
    public CarCostSettings getCarCostSettings() {
        return toApi(service.settings());
    }

    @Override
    public CarCostSettings updateCarCostSettings(CarCostSettings body) {
        return toApi(service.updateSettings(new CarSettings(
                body.getKmPerYear(),
                body.getHoldingMonths(),
                body.getFuelPrice(),
                body.getElectricityPrice(),
                body.getOpportunityRate(),
                CarAcquisition.Kind.valueOf(upper(body.getDefaultAcquisition().getValue())),
                body.getDefaultDownPaymentPermille(),
                body.getDefaultInterestRate(),
                body.getDefaultTermMonths(),
                body.getDefaultBalloonPermille(),
                body.getDefaultResalePermille())));
    }

    // --- custom fields -----------------------------------------------------------------------------------------------

    @Override
    public CarCustomFieldList getCarCustomFields() {
        return toApi(service.fields());
    }

    @Override
    public CarCustomFieldList replaceCarCustomFields(CarCustomFieldsUpdate body) {
        List<CarCustomField> fields =
                body.getFields().stream().map(CarCostsController::toDomain).toList();
        return toApi(service.replaceFields(fields));
    }

    // --- candidates --------------------------------------------------------------------------------------------------

    @Override
    public List<generated.financeflow.api.model.CarCandidate> listCarCandidates(Boolean archived) {
        return service.list(Boolean.TRUE.equals(archived)).stream()
                .map(CarCostsController::toApi)
                .toList();
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.CarCandidate createCarCandidate(CarCandidateInput body) {
        return toApi(service.create(toDomain(body)));
    }

    @Override
    public generated.financeflow.api.model.CarCandidate getCarCandidate(Long carId) {
        return toApi(service.get(carId));
    }

    @Override
    public generated.financeflow.api.model.CarCandidate updateCarCandidate(Long carId, CarCandidateInput body) {
        return toApi(service.update(carId, toDomain(body)));
    }

    @Override
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCarCandidate(Long carId) {
        service.delete(carId);
    }

    @Override
    @ResponseStatus(HttpStatus.CREATED)
    public generated.financeflow.api.model.CarCandidate duplicateCarCandidate(Long carId) {
        return toApi(service.duplicate(carId));
    }

    @Override
    public CarComparison compareCarCandidates(List<Long> ids) {
        List<CarComparisonEntry> cars = service.compare(ids).stream()
                .map(c -> new CarComparisonEntry().car(toApi(c)).details(details(c.cost())))
                .toList();
        return new CarComparison().settings(toApi(service.settings())).cars(cars);
    }

    @Override
    public CarCostPreview previewCarCost(CarCandidateInput body) {
        CostedCar costed = service.preview(toDomain(body));
        return new CarCostPreview().keyFigures(keyFigures(costed.cost())).details(details(costed.cost()));
    }

    // --- mapping in --------------------------------------------------------------------------------------------------

    private static CarCustomField toDomain(CarCustomFieldInput f) {
        return new CarCustomField(
                f.getId(),
                f.getName(),
                f.getKind() == null
                        ? null
                        : CarCustomField.Kind.valueOf(upper(f.getKind().getValue())),
                f.getUnit());
    }

    private static CarCandidate toDomain(CarCandidateInput b) {
        return new CarCandidate(
                null,
                b.getMake(),
                b.getModel(),
                b.getVariant(),
                b.getDealer(),
                b.getOfferUrl(),
                CarCandidate.Condition.valueOf(upper(b.getCondition().getValue())),
                b.getFirstRegistration() == null ? null : YearMonth.parse(b.getFirstRegistration()),
                b.getMileageKm(),
                Boolean.TRUE.equals(b.getArchived()),
                b.getNote(),
                b.getPowerHp(),
                b.getTransmission() == null
                        ? null
                        : CarCandidate.Transmission.valueOf(
                                upper(b.getTransmission().getValue())),
                b.getBody() == null
                        ? null
                        : CarCandidate.Body.valueOf(upper(b.getBody().getValue())),
                b.getTankLiters(),
                b.getBatteryKwh(),
                b.getBootLiters(),
                Money.ofCents(b.getPrice()),
                CarCandidate.Drive.valueOf(upper(b.getDrive().getValue())),
                b.getFuelConsumption(),
                b.getElectricConsumption(),
                b.getElectricSharePercent(),
                Money.ofCents(b.getInsurancePerYear()),
                Money.ofCents(b.getTaxPerYear()),
                Money.ofCents(b.getMaintenancePerYear()),
                acquisition(b.getAcquisition()),
                b.getCostItems() == null
                        ? List.of()
                        : b.getCostItems().stream()
                                .map(i -> new CarCandidate.CostItem(i.getName(), money(i.getAmountPerYear())))
                                .toList(),
                b.getCustomValues() == null
                        ? List.of()
                        : b.getCustomValues().stream()
                                .map(v -> new CarCandidate.CustomValue(
                                        v.getFieldId(), v.getNumberValue(), v.getTextValue()))
                                .toList());
    }

    /** Only the fields of the chosen kind; the others are ignored. */
    private static CarAcquisition acquisition(generated.financeflow.api.model.CarAcquisition a) {
        return switch (a.getKind()) {
            case STANDARD -> new CarAcquisition.Standard(money(a.getResaleValue()));
            case CASH -> new CarAcquisition.Cash(money(a.getResaleValue()));
            case FINANCING ->
                new CarAcquisition.Financed(
                        money(a.getDownPayment()),
                        a.getInterestRate(),
                        a.getTermMonths(),
                        money(a.getBalloon()),
                        money(a.getInstallmentOverride()),
                        money(a.getResaleValue()));
            case LEASING ->
                new CarAcquisition.Leased(
                        money(a.getSpecialPayment()),
                        money(a.getMonthlyRate()),
                        a.getTermMonths(),
                        a.getKmLimitPerYear(),
                        a.getExcessKmPrice(),
                        money(a.getFees()));
        };
    }

    // --- mapping out -------------------------------------------------------------------------------------------------

    private static CarCostSettings toApi(CarSettings s) {
        return new CarCostSettings()
                .kmPerYear(s.kmPerYear())
                .holdingMonths(s.holdingMonths())
                .fuelPrice(s.fuelPrice())
                .electricityPrice(s.electricityPrice())
                .opportunityRate(s.opportunityRate())
                .defaultAcquisition(CarStandardAcquisition.fromValue(lower(s.defaultAcquisition())))
                .defaultDownPaymentPermille(s.defaultDownPaymentPermille())
                .defaultInterestRate(s.defaultInterestRate())
                .defaultTermMonths(s.defaultTermMonths())
                .defaultBalloonPermille(s.defaultBalloonPermille())
                .defaultResalePermille(s.defaultResalePermille())
                .standardTerms(s.standardText());
    }

    private static CarCustomFieldList toApi(List<CarCostService.FieldUsage> fields) {
        return new CarCustomFieldList()
                .fields(fields.stream()
                        .map(u -> new generated.financeflow.api.model.CarCustomField()
                                .id(u.field().id())
                                .name(u.field().name())
                                .kind(CarCustomFieldKind.fromValue(
                                        lower(u.field().kind())))
                                .unit(u.field().unit())
                                .usedBy(u.usedBy()))
                        .toList());
    }

    private static generated.financeflow.api.model.CarCandidate toApi(CostedCar costed) {
        return new generated.financeflow.api.model.CarCandidate()
                .id(costed.car().id())
                .data(data(costed.car()))
                .keyFigures(keyFigures(costed.cost()));
    }

    private static CarCandidateInput data(CarCandidate c) {
        return new CarCandidateInput()
                .make(c.make())
                .model(c.model())
                .variant(c.variant())
                .dealer(c.dealer())
                .offerUrl(c.offerUrl())
                .condition(CarCondition.fromValue(lower(c.condition())))
                .firstRegistration(
                        c.firstRegistration() == null
                                ? null
                                : c.firstRegistration().toString())
                .mileageKm(c.mileageKm())
                .archived(c.archived())
                .note(c.note())
                .powerHp(c.powerHp())
                .transmission(c.transmission() == null ? null : CarTransmission.fromValue(lower(c.transmission())))
                .body(c.body() == null ? null : CarBody.fromValue(lower(c.body())))
                .tankLiters(c.tankLiters())
                .batteryKwh(c.batteryKwh())
                .bootLiters(c.bootLiters())
                .price(c.price().cents())
                .drive(CarDrive.fromValue(lower(c.drive())))
                .fuelConsumption(c.fuelConsumption())
                .electricConsumption(c.electricConsumption())
                .electricSharePercent(c.electricSharePercent())
                .insurancePerYear(c.insurancePerYear().cents())
                .taxPerYear(c.taxPerYear().cents())
                .maintenancePerYear(c.maintenancePerYear().cents())
                .acquisition(acquisition(c.acquisition()))
                .costItems(c.costItems().stream()
                        .map(i -> new CarCostItem()
                                .name(i.name())
                                .amountPerYear(i.amountPerYear().cents()))
                        .toList())
                .customValues(c.customValues().stream()
                        .map(v -> new CarCustomValue()
                                .fieldId(v.fieldId())
                                .numberValue(v.numberValue())
                                .textValue(v.textValue()))
                        .toList());
    }

    private static generated.financeflow.api.model.CarAcquisition acquisition(CarAcquisition a) {
        generated.financeflow.api.model.CarAcquisition api = new generated.financeflow.api.model.CarAcquisition()
                .kind(CarAcquisitionKind.fromValue(lower(a.kind())));
        switch (a) {
            case CarAcquisition.Standard s -> api.setResaleValue(cents(s.resaleValue()));
            case CarAcquisition.Cash s -> api.setResaleValue(cents(s.resaleValue()));
            case CarAcquisition.Financed f ->
                api.downPayment(cents(f.downPayment()))
                        .interestRate(f.interestRate())
                        .termMonths(f.termMonths())
                        .balloon(cents(f.balloon()))
                        .installmentOverride(cents(f.installmentOverride()))
                        .resaleValue(cents(f.resaleValue()));
            case CarAcquisition.Leased l ->
                api.specialPayment(cents(l.specialPayment()))
                        .monthlyRate(cents(l.monthlyRate()))
                        .termMonths(l.termMonths())
                        .kmLimitPerYear(l.kmLimitPerYear())
                        .excessKmPrice(l.excessKmPrice())
                        .fees(cents(l.fees()));
        }
        return api;
    }

    private static CarKeyFigures keyFigures(CarCost c) {
        return new CarKeyFigures()
                .fullCostPerMonth(c.fullCostPerMonth().cents())
                .fromAccountPerMonth(c.fromAccountPerMonth().cents())
                .costPerKm(c.costPerKm().cents())
                .months(c.months())
                .acquisitionUsed(CarAcquisitionKind.fromValue(lower(c.acquisitionUsed())))
                .standard(c.standard())
                .standardTerms(c.standardTerms())
                .rangeElectricKm(c.range().electricKm())
                .rangeFuelKm(c.range().fuelKm())
                .hints(c.hints());
    }

    private static CarCostDetails details(CarCost c) {
        return new CarCostDetails()
                .breakdown(c.breakdown().stream()
                        .map(l -> new CarBreakdownLine()
                                .kind(CarBreakdownKind.fromValue(lower(l.kind())))
                                .label(l.label())
                                .amount(l.amount().cents()))
                        .toList())
                .oneOffs(c.oneOffs().stream()
                        .map(o -> new CarOneOff()
                                .kind(CarOneOffKind.fromValue(lower(o.kind())))
                                .label(o.label())
                                .amount(o.amount().cents())
                                .month(o.month()))
                        .toList())
                .installment(cents(c.installment()))
                .computedInstallment(cents(c.computedInstallment()))
                .totalInterest(cents(c.totalInterest()))
                .lossInValue(cents(c.lossInValue()))
                .leasingCost(cents(c.leasingCost()))
                .resaleValue(cents(c.resaleValue()))
                .opportunityInterest(c.opportunityInterest().cents())
                .energyPerMonth(c.energyPerMonth().cents())
                .fixedPerMonth(c.fixedPerMonth().cents());
    }

    private static Money money(Long cents) {
        return cents == null ? null : Money.ofCents(cents);
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static String upper(String text) {
        return text.toUpperCase(Locale.ROOT);
    }
}
