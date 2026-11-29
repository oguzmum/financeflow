package financeflow.planning.persistence;

import static financeflow.ledger.schema.Tables.CAR_CANDIDATE;
import static financeflow.ledger.schema.Tables.CAR_COMPARISON_SETTINGS;
import static financeflow.ledger.schema.Tables.CAR_COST_ITEM;
import static financeflow.ledger.schema.Tables.CAR_CUSTOM_FIELD;
import static financeflow.ledger.schema.Tables.CAR_CUSTOM_VALUE;
import static org.jooq.impl.DSL.count;

import financeflow.ledger.schema.tables.records.CarCandidateRecord;
import financeflow.ledger.schema.tables.records.CarComparisonSettingsRecord;
import financeflow.planning.domain.CarAcquisition;
import financeflow.planning.domain.CarCandidate;
import financeflow.planning.domain.CarCostRepository;
import financeflow.planning.domain.CarCustomField;
import financeflow.planning.domain.CarSettings;
import financeflow.shared.Money;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * jOOQ adapter for {@link CarCostRepository}. Enums are stored as lower-case text, the acquisition as one column per
 * field with the fields of the other kinds {@code NULL}; a year-month as the 1st of the month. Lines and values of a
 * car are replaced as a whole on every write.
 */
@Repository
class JooqCarCostRepository implements CarCostRepository {

    private final DSLContext dsl;

    JooqCarCostRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    // --- settings ----------------------------------------------------------------------------------------------------

    @Override
    public CarSettings settings() {
        CarComparisonSettingsRecord r = dsl.selectFrom(CAR_COMPARISON_SETTINGS).fetchSingle();
        return new CarSettings(
                r.getKmPerYear(),
                r.getHoldingMonths(),
                r.getFuelPrice(),
                r.getElectricityPrice(),
                r.getOpportunityRate(),
                CarAcquisition.Kind.valueOf(upper(r.getDefaultAcquisition())),
                r.getDefaultDownPaymentPermille(),
                r.getDefaultInterestRate(),
                r.getDefaultTermMonths(),
                r.getDefaultBalloonPermille(),
                r.getDefaultResalePermille());
    }

    @Override
    public void saveSettings(CarSettings s) {
        dsl.update(CAR_COMPARISON_SETTINGS)
                .set(CAR_COMPARISON_SETTINGS.KM_PER_YEAR, s.kmPerYear())
                .set(CAR_COMPARISON_SETTINGS.HOLDING_MONTHS, s.holdingMonths())
                .set(CAR_COMPARISON_SETTINGS.FUEL_PRICE, s.fuelPrice())
                .set(CAR_COMPARISON_SETTINGS.ELECTRICITY_PRICE, s.electricityPrice())
                .set(CAR_COMPARISON_SETTINGS.OPPORTUNITY_RATE, s.opportunityRate())
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_ACQUISITION, lower(s.defaultAcquisition()))
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_DOWN_PAYMENT_PERMILLE, s.defaultDownPaymentPermille())
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_INTEREST_RATE, s.defaultInterestRate())
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_TERM_MONTHS, s.defaultTermMonths())
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_BALLOON_PERMILLE, s.defaultBalloonPermille())
                .set(CAR_COMPARISON_SETTINGS.DEFAULT_RESALE_PERMILLE, s.defaultResalePermille())
                .execute();
    }

    // --- custom fields -----------------------------------------------------------------------------------------------

    @Override
    public List<CarCustomField> fields() {
        return dsl.selectFrom(CAR_CUSTOM_FIELD)
                .orderBy(CAR_CUSTOM_FIELD.POSITION)
                .fetch(r -> new CarCustomField(
                        r.getId(), r.getName(), CarCustomField.Kind.valueOf(upper(r.getKind())), r.getUnit()));
    }

    @Override
    public Map<Long, Integer> fieldUsage() {
        return dsl.select(CAR_CUSTOM_VALUE.FIELD_ID, count())
                .from(CAR_CUSTOM_VALUE)
                .groupBy(CAR_CUSTOM_VALUE.FIELD_ID)
                .fetchMap(CAR_CUSTOM_VALUE.FIELD_ID, count());
    }

    @Override
    public void replaceFields(List<CarCustomField> fields) {
        List<Long> kept =
                fields.stream().map(CarCustomField::id).filter(Objects::nonNull).toList();
        dsl.deleteFrom(CAR_CUSTOM_FIELD).where(CAR_CUSTOM_FIELD.ID.notIn(kept)).execute();
        for (int position = 0; position < fields.size(); position++) {
            CarCustomField f = fields.get(position);
            if (f.id() == null) {
                dsl.insertInto(CAR_CUSTOM_FIELD)
                        .set(CAR_CUSTOM_FIELD.NAME, f.name())
                        .set(CAR_CUSTOM_FIELD.KIND, lower(f.kind()))
                        .set(CAR_CUSTOM_FIELD.UNIT, f.unit())
                        .set(CAR_CUSTOM_FIELD.POSITION, position)
                        .execute();
            } else {
                dsl.update(CAR_CUSTOM_FIELD)
                        .set(CAR_CUSTOM_FIELD.NAME, f.name())
                        .set(CAR_CUSTOM_FIELD.UNIT, f.unit())
                        .set(CAR_CUSTOM_FIELD.POSITION, position)
                        .where(CAR_CUSTOM_FIELD.ID.eq(f.id()))
                        .execute();
            }
        }
    }

    // --- candidates --------------------------------------------------------------------------------------------------

    @Override
    public List<CarCandidate> candidates(Boolean archived) {
        Condition where = archived == null ? DSL.noCondition() : CAR_CANDIDATE.ARCHIVED.eq(archived);
        return load(where);
    }

    @Override
    public List<CarCandidate> candidates(List<Long> ids) {
        return load(CAR_CANDIDATE.ID.in(ids));
    }

    @Override
    public Optional<CarCandidate> candidate(long id) {
        return load(CAR_CANDIDATE.ID.eq(id)).stream().findFirst();
    }

    /** Three queries for any number of cars: the cars, their lines, their values. */
    private List<CarCandidate> load(Condition where) {
        List<CarCandidateRecord> rows = dsl.selectFrom(CAR_CANDIDATE)
                .where(where)
                .orderBy(CAR_CANDIDATE.ID)
                .fetch();
        if (rows.isEmpty()) {
            return List.of();
        }
        Collection<Long> ids = rows.stream().map(CarCandidateRecord::getId).toList();
        Map<Long, List<CarCandidate.CostItem>> items = dsl.selectFrom(CAR_COST_ITEM)
                .where(CAR_COST_ITEM.CANDIDATE_ID.in(ids))
                .orderBy(CAR_COST_ITEM.CANDIDATE_ID, CAR_COST_ITEM.POSITION)
                .fetchGroups(
                        CAR_COST_ITEM.CANDIDATE_ID,
                        r -> new CarCandidate.CostItem(r.getName(), Money.ofCents(r.getAmountPerYear())));
        Map<Long, List<CarCandidate.CustomValue>> values = dsl.select(CAR_CUSTOM_VALUE.fields())
                .from(CAR_CUSTOM_VALUE)
                .join(CAR_CUSTOM_FIELD)
                .on(CAR_CUSTOM_FIELD.ID.eq(CAR_CUSTOM_VALUE.FIELD_ID))
                .where(CAR_CUSTOM_VALUE.CANDIDATE_ID.in(ids))
                .orderBy(CAR_CUSTOM_VALUE.CANDIDATE_ID, CAR_CUSTOM_FIELD.POSITION)
                .fetchGroups(
                        CAR_CUSTOM_VALUE.CANDIDATE_ID,
                        r -> new CarCandidate.CustomValue(
                                r.get(CAR_CUSTOM_VALUE.FIELD_ID),
                                r.get(CAR_CUSTOM_VALUE.NUMBER_VALUE),
                                r.get(CAR_CUSTOM_VALUE.TEXT_VALUE)));
        List<CarCandidate> result = new ArrayList<>(rows.size());
        for (CarCandidateRecord r : rows) {
            result.add(
                    toDomain(r, items.getOrDefault(r.getId(), List.of()), values.getOrDefault(r.getId(), List.of())));
        }
        return result;
    }

    @Override
    public long insert(CarCandidate c) {
        CarCandidateRecord record = dsl.newRecord(CAR_CANDIDATE);
        fill(record, c);
        record.store();
        writeChildren(record.getId(), c);
        return record.getId();
    }

    @Override
    public boolean update(long id, CarCandidate c) {
        CarCandidateRecord record =
                dsl.selectFrom(CAR_CANDIDATE).where(CAR_CANDIDATE.ID.eq(id)).fetchOne();
        if (record == null) {
            return false;
        }
        fill(record, c);
        record.store();
        dsl.deleteFrom(CAR_COST_ITEM).where(CAR_COST_ITEM.CANDIDATE_ID.eq(id)).execute();
        dsl.deleteFrom(CAR_CUSTOM_VALUE)
                .where(CAR_CUSTOM_VALUE.CANDIDATE_ID.eq(id))
                .execute();
        writeChildren(id, c);
        return true;
    }

    @Override
    public boolean delete(long id) {
        return dsl.deleteFrom(CAR_CANDIDATE).where(CAR_CANDIDATE.ID.eq(id)).execute() > 0;
    }

    private void writeChildren(long id, CarCandidate c) {
        for (int position = 0; position < c.costItems().size(); position++) {
            CarCandidate.CostItem item = c.costItems().get(position);
            dsl.insertInto(CAR_COST_ITEM)
                    .set(CAR_COST_ITEM.CANDIDATE_ID, id)
                    .set(CAR_COST_ITEM.NAME, item.name())
                    .set(CAR_COST_ITEM.AMOUNT_PER_YEAR, item.amountPerYear().cents())
                    .set(CAR_COST_ITEM.POSITION, position)
                    .execute();
        }
        for (CarCandidate.CustomValue value : c.customValues()) {
            dsl.insertInto(CAR_CUSTOM_VALUE)
                    .set(CAR_CUSTOM_VALUE.CANDIDATE_ID, id)
                    .set(CAR_CUSTOM_VALUE.FIELD_ID, value.fieldId())
                    .set(CAR_CUSTOM_VALUE.NUMBER_VALUE, value.numberValue())
                    .set(CAR_CUSTOM_VALUE.TEXT_VALUE, value.textValue())
                    .execute();
        }
    }

    private static void fill(CarCandidateRecord r, CarCandidate c) {
        r.setMake(c.make());
        r.setModel(c.model());
        r.setVariant(c.variant());
        r.setDealer(c.dealer());
        r.setOfferUrl(c.offerUrl());
        r.setCondition(lower(c.condition()));
        r.setFirstRegistration(
                c.firstRegistration() == null ? null : c.firstRegistration().atDay(1));
        r.setMileageKm(c.mileageKm());
        r.setArchived(c.archived());
        r.setNote(c.note());
        r.setPowerHp(c.powerHp());
        r.setTransmission(lower(c.transmission()));
        r.setBody(lower(c.body()));
        r.setTankLiters(c.tankLiters());
        r.setBatteryKwh(c.batteryKwh());
        r.setBootLiters(c.bootLiters());
        r.setPrice(c.price().cents());
        r.setDrive(lower(c.drive()));
        r.setFuelConsumption(c.fuelConsumption());
        r.setElectricConsumption(c.electricConsumption());
        r.setElectricSharePercent(c.electricSharePercent());
        r.setInsurancePerYear(c.insurancePerYear().cents());
        r.setTaxPerYear(c.taxPerYear().cents());
        r.setMaintenancePerYear(c.maintenancePerYear().cents());
        r.setAcquisition(lower(c.acquisition().kind()));
        r.setResaleValue(null);
        r.setDownPayment(null);
        r.setInterestRate(null);
        r.setTermMonths(null);
        r.setBalloon(null);
        r.setInstallmentOverride(null);
        r.setSpecialPayment(null);
        r.setMonthlyRate(null);
        r.setKmLimitPerYear(null);
        r.setExcessKmPrice(null);
        r.setFees(null);
        switch (c.acquisition()) {
            case CarAcquisition.Standard s -> r.setResaleValue(cents(s.resaleValue()));
            case CarAcquisition.Cash s -> r.setResaleValue(cents(s.resaleValue()));
            case CarAcquisition.Financed f -> {
                r.setDownPayment(cents(f.downPayment()));
                r.setInterestRate(f.interestRate());
                r.setTermMonths(f.termMonths());
                r.setBalloon(cents(f.balloon()));
                r.setInstallmentOverride(cents(f.installmentOverride()));
                r.setResaleValue(cents(f.resaleValue()));
            }
            case CarAcquisition.Leased l -> {
                r.setSpecialPayment(cents(l.specialPayment()));
                r.setMonthlyRate(cents(l.monthlyRate()));
                r.setTermMonths(l.termMonths());
                r.setKmLimitPerYear(l.kmLimitPerYear());
                r.setExcessKmPrice(l.excessKmPrice());
                r.setFees(cents(l.fees()));
            }
        }
    }

    private static CarCandidate toDomain(
            CarCandidateRecord r, List<CarCandidate.CostItem> items, List<CarCandidate.CustomValue> values) {
        CarAcquisition acquisition = switch (CarAcquisition.Kind.valueOf(upper(r.getAcquisition()))) {
            case STANDARD -> new CarAcquisition.Standard(money(r.getResaleValue()));
            case CASH -> new CarAcquisition.Cash(money(r.getResaleValue()));
            case FINANCING ->
                new CarAcquisition.Financed(
                        money(r.getDownPayment()),
                        r.getInterestRate(),
                        r.getTermMonths(),
                        money(r.getBalloon()),
                        money(r.getInstallmentOverride()),
                        money(r.getResaleValue()));
            case LEASING ->
                new CarAcquisition.Leased(
                        money(r.getSpecialPayment()),
                        money(r.getMonthlyRate()),
                        r.getTermMonths(),
                        r.getKmLimitPerYear(),
                        r.getExcessKmPrice(),
                        money(r.getFees()));
        };
        return new CarCandidate(
                r.getId(),
                r.getMake(),
                r.getModel(),
                r.getVariant(),
                r.getDealer(),
                r.getOfferUrl(),
                CarCandidate.Condition.valueOf(upper(r.getCondition())),
                r.getFirstRegistration() == null ? null : YearMonth.from(r.getFirstRegistration()),
                r.getMileageKm(),
                r.getArchived(),
                r.getNote(),
                r.getPowerHp(),
                r.getTransmission() == null ? null : CarCandidate.Transmission.valueOf(upper(r.getTransmission())),
                r.getBody() == null ? null : CarCandidate.Body.valueOf(upper(r.getBody())),
                r.getTankLiters(),
                r.getBatteryKwh(),
                r.getBootLiters(),
                Money.ofCents(r.getPrice()),
                CarCandidate.Drive.valueOf(upper(r.getDrive())),
                r.getFuelConsumption(),
                r.getElectricConsumption(),
                r.getElectricSharePercent(),
                Money.ofCents(r.getInsurancePerYear()),
                Money.ofCents(r.getTaxPerYear()),
                Money.ofCents(r.getMaintenancePerYear()),
                acquisition,
                items,
                values);
    }

    private static Money money(Long cents) {
        return cents == null ? null : Money.ofCents(cents);
    }

    private static Long cents(Money money) {
        return money == null ? null : money.cents();
    }

    private static String lower(Enum<?> value) {
        return value == null ? null : value.name().toLowerCase(Locale.ROOT);
    }

    private static String upper(String text) {
        return text.toUpperCase(Locale.ROOT);
    }
}
