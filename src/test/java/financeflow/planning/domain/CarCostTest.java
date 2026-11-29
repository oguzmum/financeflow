package financeflow.planning.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import financeflow.planning.domain.CarAcquisition.Cash;
import financeflow.planning.domain.CarAcquisition.Financed;
import financeflow.planning.domain.CarAcquisition.Kind;
import financeflow.planning.domain.CarAcquisition.Leased;
import financeflow.planning.domain.CarAcquisition.Standard;
import financeflow.planning.domain.CarCandidate.Drive;
import financeflow.planning.domain.CarCost.LineKind;
import financeflow.planning.domain.CarCost.OneOffKind;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The car cost calculation (WP-47): pure domain code. Every expected value is computed by hand. Base car: 30.000 €,
 * 6,0 l/100 km at 1,80 €/l and 15.000 km → 135,00 € energy; insurance 600, tax 120, maintenance 480 per year → 100,00 €
 * fixed per month.
 */
class CarCostTest {

    private static final CarSettings CASH_STANDARD = settings(Kind.CASH, "0");

    @Nested
    class Energy {

        @Test
        void combustion() {
            CarCost cost = cost(car().build(), CASH_STANDARD);

            assertThat(cost.energyPerMonth()).isEqualTo(euros("135.00"));
            assertThat(line(cost, LineKind.ENERGY)).isEqualTo(euros("135.00"));
        }

        @Test
        void electric() {
            // 15.000 / 12 / 100 × 17,0 kWh × 0,35 € = 74,375 €
            CarCost cost = cost(car().drive(Drive.ELECTRIC).electric("17.0").build(), CASH_STANDARD);

            assertThat(cost.energyPerMonth()).isEqualTo(euros("74.38"));
        }

        @Test
        void pluginMixesByTheElectricShare() {
            // 60 % × 18,0 × 0,35 + 40 % × 5,5 × 1,80 = 3,78 + 3,96 = 7,74 € per 100 km, × 12,5 = 96,75 €
            CarCost cost = cost(
                    car().drive(Drive.PLUGIN_HYBRID)
                            .fuel("5.5")
                            .electric("18.0")
                            .share(60)
                            .build(),
                    CASH_STANDARD);

            assertThat(cost.energyPerMonth()).isEqualTo(euros("96.75"));
        }
    }

    @Nested
    class Range {

        @Test
        void tankAndBatteryByConsumption() {
            CarCandidate plugin = car().drive(Drive.PLUGIN_HYBRID)
                    .fuel("5.5")
                    .electric("18.0")
                    .share(60)
                    .tank(40)
                    .battery("15.0")
                    .build();

            // 40 / 5,5 × 100 = 727; 15,0 / 18,0 × 100 = 83
            assertThat(plugin.range()).isEqualTo(new CarCandidate.Range(83, 727));
            assertThat(car().tank(50).build().range()).isEqualTo(new CarCandidate.Range(null, 833));
        }

        @Test
        void emptyWithoutTheData() {
            assertThat(car().build().range()).isEqualTo(new CarCandidate.Range(null, null));
            assertThat(car().drive(Drive.ELECTRIC).electric("17.0").build().range())
                    .isEqualTo(new CarCandidate.Range(null, null));
        }
    }

    @Nested
    class CashPurchase {

        @Test
        void lossInValueOverTheHoldingPeriod() {
            // resale 40 % = 12.000; loss 18.000 / 72 = 250,00; + 135,00 energy + 100,00 fixed
            CarCost cost = cost(car().build(), CASH_STANDARD);

            assertThat(cost.acquisitionUsed()).isEqualTo(Kind.CASH);
            assertThat(cost.standard()).isTrue();
            assertThat(cost.standardTerms()).isEqualTo("Standard: bar, Restwert 40 %");
            assertThat(cost.resaleValue()).isEqualTo(euros("12000.00"));
            assertThat(cost.lossInValue()).isEqualTo(euros("18000.00"));
            assertThat(cost.fullCostPerMonth()).isEqualTo(euros("485.00"));
            assertThat(cost.fromAccountPerMonth()).isEqualTo(euros("235.00"));
            assertThat(cost.costPerKm()).isEqualTo(euros("0.39")); // 485 × 12 / 15.000 = 0,388
            assertThat(cost.oneOffs())
                    .containsExactly(new CarCost.OneOff(OneOffKind.PURCHASE, "Kaufpreis", euros("30000.00"), 0));
            assertThat(cost.breakdown())
                    .extracting(CarCost.Line::label)
                    .containsExactly("Wertverlust", "Versicherung", "Steuer", "Wartung & Reifen", "Energie");
        }

        @Test
        void ownResaleValueWins() {
            CarCost cost = cost(car().acquisition(new Cash(euros("15000.00"))).build(), CASH_STANDARD);

            assertThat(cost.standard()).isFalse();
            assertThat(cost.standardTerms()).isNull();
            assertThat(cost.lossInValue()).isEqualTo(euros("15000.00"));
        }

        @Test
        void opportunityInterestZeroHasNoLine() {
            CarCost cost = cost(car().build(), CASH_STANDARD);

            assertThat(cost.opportunityInterest()).isEqualTo(Money.ZERO);
            assertThat(cost.breakdown()).extracting(CarCost.Line::kind).doesNotContain(LineKind.OPPORTUNITY);
        }

        @Test
        void opportunityInterestOnThePricePaidUpFront() {
            // 30.000 × 2 % × 72 / 12 = 3.600 → 50,00 per month
            CarCost cost = cost(car().build(), settings(Kind.CASH, "2"));

            assertThat(cost.opportunityInterest()).isEqualTo(euros("3600.00"));
            assertThat(line(cost, LineKind.OPPORTUNITY)).isEqualTo(euros("50.00"));
            assertThat(cost.fullCostPerMonth()).isEqualTo(euros("535.00"));
        }
    }

    @Nested
    class Financing {

        /**
         * A bank's installment calculator: 20.000 € at 3,99 % Sollzins over 48 months, no balloon → 451,49 € per month.
         */
        @Test
        void annuityWithoutBalloonMatchesTheBankOffer() {
            assertThat(CarCost.annuity(euros("20000.00"), new BigDecimal("3.99"), 48, Money.ZERO))
                    .isEqualTo(euros("451.49"));
        }

        /**
         * The standard purchase on 40.000 €: 20 % down = 8.000, loan 32.000, balloon 35 % = 14.000, 3,99 %, 48 months →
         * 452,89 € per month; schedule interest 3.738,86 €, last payment 14.453,03 € (balloon incl. the rest).
         */
        @Test
        void standardFinancingWithBalloon() {
            CarCost cost = cost(car().price("40000.00").build(), CarSettings.DEFAULTS);

            assertThat(cost.acquisitionUsed()).isEqualTo(Kind.FINANCING);
            assertThat(cost.standardTerms()).isEqualTo("Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate");
            assertThat(cost.installment()).isEqualTo(euros("452.89"));
            assertThat(cost.computedInstallment()).isEqualTo(euros("452.89"));
            assertThat(cost.totalInterest()).isEqualTo(euros("3738.86"));
            assertThat(cost.oneOffs())
                    .containsExactly(
                            new CarCost.OneOff(OneOffKind.DOWN_PAYMENT, "Anzahlung", euros("8000.00"), 0),
                            new CarCost.OneOff(OneOffKind.BALLOON, "Schlussrate", euros("14453.03"), 48));
            assertThat(cost.hints()).containsExactly(CarCost.TERM_HINT); // 48 ≠ 72
            // loss 24.000 / 72 = 333,333…; interest 3.738,86 / 72 = 51,928…; + 235,00
            assertThat(cost.fullCostPerMonth()).isEqualTo(euros("620.26"));
            assertThat(cost.fromAccountPerMonth()).isEqualTo(euros("687.89"));
        }

        @Test
        void aSettingsChangeRecalculatesStandardCars() {
            CarCandidate car = car().price("40000.00").build();
            CarSettings longer = new CarSettings(
                    15_000,
                    48,
                    new BigDecimal("1.800"),
                    new BigDecimal("0.350"),
                    BigDecimal.ZERO,
                    Kind.FINANCING,
                    100,
                    new BigDecimal("2.000"),
                    48,
                    0,
                    400);

            CarCost cost = cost(car, longer);

            assertThat(cost.standardTerms()).isEqualTo("Standard: 10 % an, 2 %, 48 M, ohne Schlussrate");
            assertThat(cost.installment())
                    .isEqualTo(CarCost.annuity(euros("36000.00"), new BigDecimal("2"), 48, Money.ZERO));
            assertThat(cost.hints()).isEmpty();
            assertThat(cost(car, CASH_STANDARD).acquisitionUsed()).isEqualTo(Kind.CASH);
        }

        @Test
        void zeroPercent() {
            CarCost cost = cost(
                    car().price("15000.00")
                            .acquisition(new Financed(euros("3000.00"), BigDecimal.ZERO, 24, Money.ZERO, null, null))
                            .build(),
                    CASH_STANDARD);

            assertThat(cost.installment()).isEqualTo(euros("500.00"));
            assertThat(cost.totalInterest()).isEqualTo(Money.ZERO);
            assertThat(line(cost, LineKind.INTEREST)).isEqualTo(Money.ZERO);
        }

        @Test
        void installmentFromTheOfferOverridesTheAnnuity() {
            CarCost cost = cost(
                    car().price("25000.00")
                            .acquisition(new Financed(
                                    euros("5000.00"), new BigDecimal("3.99"), 48, Money.ZERO, euros("449.00"), null))
                            .build(),
                    CASH_STANDARD);

            assertThat(cost.computedInstallment()).isEqualTo(euros("451.49"));
            assertThat(cost.installment()).isEqualTo(euros("449.00"));
            assertThat(cost.fromAccountPerMonth()).isEqualTo(euros("684.00"));
        }

        @Test
        void opportunityInterestOnTheDownPayment() {
            // 8.000 × 3 % × 72 / 12 = 1.440
            CarCost cost = cost(car().price("40000.00").build(), withOpportunity(CarSettings.DEFAULTS, "3"));

            assertThat(cost.opportunityInterest()).isEqualTo(euros("1440.00"));
            assertThat(line(cost, LineKind.OPPORTUNITY)).isEqualTo(euros("20.00"));
        }

        @Test
        void rateThatDoesNotCoverTheInterestIsRejected() {
            // first month: 20.000 × 3,99 % / 12 = 66,50
            CarCandidate car = car().price("25000.00")
                    .acquisition(new Financed(
                            euros("5000.00"), new BigDecimal("3.99"), 48, Money.ZERO, euros("66.50"), null))
                    .build();

            assertThatThrownBy(() -> cost(car, CASH_STANDARD))
                    .isInstanceOf(CarCostViolation.class)
                    .hasMessageStartingWith("Rate deckt die Zinsen nicht")
                    .extracting("field")
                    .isEqualTo("acquisition.installmentOverride");
        }

        @Test
        void balloonMustBeBelowTheLoan() {
            CarCandidate car = car().price("25000.00")
                    .acquisition(
                            new Financed(euros("5000.00"), new BigDecimal("3.99"), 48, euros("20000.00"), null, null))
                    .build();

            assertThatThrownBy(() -> car.checked(Map.of()))
                    .isInstanceOf(CarCostViolation.class)
                    .extracting("field")
                    .isEqualTo("acquisition.balloon");
        }

        @Test
        void downPaymentAbovePriceIsRejected() {
            CarCandidate car = car().price("25000.00")
                    .acquisition(new Financed(euros("25000.01"), new BigDecimal("3.99"), 48, Money.ZERO, null, null))
                    .build();

            assertThatThrownBy(() -> car.checked(Map.of()))
                    .isInstanceOf(CarCostViolation.class)
                    .hasMessage("Die Anzahlung ist höher als der Preis.");
        }
    }

    @Nested
    class Leasing {

        private Leased leasing(int kmLimit) {
            return new Leased(
                    euros("3000.00"), euros("299.00"), 36, kmLimit, new BigDecimal("0.100"), euros("1000.00"));
        }

        @Test
        void withoutExcessKm() {
            // 3.000 + 299 × 36 + 1.000 = 14.764 / 36 = 410,111…; + 235,00
            CarCost cost = cost(car().acquisition(leasing(15_000)).build(), CASH_STANDARD);

            assertThat(cost.acquisitionUsed()).isEqualTo(Kind.LEASING);
            assertThat(cost.months()).isEqualTo(36);
            assertThat(cost.leasingCost()).isEqualTo(euros("14764.00"));
            assertThat(cost.lossInValue()).isNull();
            assertThat(cost.fullCostPerMonth()).isEqualTo(euros("645.11"));
            assertThat(cost.fromAccountPerMonth()).isEqualTo(euros("534.00"));
            assertThat(cost.oneOffs())
                    .extracting(CarCost.OneOff::kind)
                    .containsExactly(OneOffKind.SPECIAL_PAYMENT, OneOffKind.FEES);
            assertThat(cost.breakdown().getFirst().label()).isEqualTo("Leasing");
        }

        @Test
        void withExcessKm() {
            // 5.000 km over the limit × 36 / 12 × 0,10 € = 1.500 → 16.264 / 36 = 451,777…
            CarCost cost = cost(car().acquisition(leasing(10_000)).build(), CASH_STANDARD);

            assertThat(cost.leasingCost()).isEqualTo(euros("16264.00"));
            assertThat(cost.fullCostPerMonth()).isEqualTo(euros("686.78"));
            assertThat(cost.oneOffs().getLast())
                    .isEqualTo(new CarCost.OneOff(OneOffKind.EXCESS_KM, "Mehrkilometer", euros("1500.00"), 36));
        }

        @Test
        void opportunityInterestOnTheSpecialPayment() {
            // 3.000 × 4 % × 36 / 12 = 360
            CarCost cost = cost(car().acquisition(leasing(15_000)).build(), settings(Kind.CASH, "4"));

            assertThat(cost.opportunityInterest()).isEqualTo(euros("360.00"));
        }
    }

    @Nested
    class Breakdown {

        @Test
        void extraLinesByNameAfterEnergy() {
            CarCost cost = cost(
                    car().items(List.of(
                                    new CarCandidate.CostItem("Stellplatz", euros("600.00")),
                                    new CarCandidate.CostItem("ADAC", euros("54.00"))))
                            .build(),
                    CASH_STANDARD);

            assertThat(cost.breakdown())
                    .extracting(CarCost.Line::label)
                    .containsExactly(
                            "Wertverlust",
                            "Versicherung",
                            "Steuer",
                            "Wartung & Reifen",
                            "Energie",
                            "Stellplatz",
                            "ADAC");
            assertThat(cost.fixedPerMonth()).isEqualTo(euros("154.50"));
        }

        /** 2.000 random cars: the lines always add up to the full cost exactly, each within a cent of its exact value. */
        @Test
        void linesAddUpToTheFullCostExactly() {
            Random random = new Random(47);
            for (int i = 0; i < 2_000; i++) {
                long price = 500_000 + random.nextInt(8_000_000);
                CarAcquisition acquisition = switch (random.nextInt(4)) {
                    case 0 -> new Standard(null);
                    case 1 -> new Cash(Money.ofCents(price * random.nextInt(90) / 100));
                    case 2 ->
                        new Financed(
                                Money.ofCents(price * random.nextInt(50) / 100),
                                BigDecimal.valueOf(random.nextInt(9_000), 3),
                                6 + random.nextInt(115),
                                Money.ofCents(price * random.nextInt(40) / 100),
                                null,
                                null);
                    default ->
                        new Leased(
                                Money.ofCents(random.nextInt(500_000)),
                                Money.ofCents(10_000 + random.nextInt(90_000)),
                                6 + random.nextInt(55),
                                5_000 + random.nextInt(30_000),
                                BigDecimal.valueOf(random.nextInt(300), 3),
                                Money.ofCents(random.nextInt(200_000)));
                };
                List<CarCandidate.CostItem> items = new ArrayList<>();
                for (int k = random.nextInt(4); k > 0; k--) {
                    items.add(new CarCandidate.CostItem("Posten " + k, Money.ofCents(random.nextInt(100_000))));
                }
                CarCandidate car = car().price(BigDecimal.valueOf(price, 2).toPlainString())
                        .fuel(BigDecimal.valueOf(30 + random.nextInt(100), 1).toPlainString())
                        .insurance(random.nextInt(200_000))
                        .acquisition(acquisition)
                        .items(items)
                        .build();
                CarSettings settings = withOpportunity(
                        random.nextBoolean() ? CarSettings.DEFAULTS : CASH_STANDARD,
                        BigDecimal.valueOf(random.nextInt(500), 2).toPlainString());

                CarCost cost = cost(car, settings);

                assertThat(Money.sum(cost.breakdown().stream()
                                .map(CarCost.Line::amount)
                                .toList()))
                        .as("car %d", i)
                        .isEqualTo(cost.fullCostPerMonth());
            }
        }

        @Test
        void allocationGivesTheLeftoverCentsToTheLargestRemainders() {
            List<Money> lines = CarCost.allocate(
                    List.of(new BigDecimal("100.4"), new BigDecimal("200.4"), new BigDecimal("50.7")),
                    Money.ofCents(352));

            assertThat(lines).containsExactly(Money.ofCents(100), Money.ofCents(201), Money.ofCents(51));
        }
    }

    @Nested
    class Validation {

        @Test
        void standardWithBalloonAboveTheLoanIsRejected() {
            CarSettings bad = new CarSettings(
                    15_000,
                    72,
                    new BigDecimal("1.8"),
                    new BigDecimal("0.35"),
                    BigDecimal.ZERO,
                    Kind.FINANCING,
                    300,
                    new BigDecimal("3.99"),
                    48,
                    700,
                    400);

            assertThatThrownBy(bad::checked)
                    .isInstanceOf(CarCostViolation.class)
                    .extracting("field")
                    .isEqualTo("defaultBalloonPermille");
        }

        @Test
        void cashStandardIgnoresTheFinancingCombination() {
            CarSettings cash = new CarSettings(
                    15_000,
                    72,
                    new BigDecimal("1.8"),
                    new BigDecimal("0.35"),
                    BigDecimal.ZERO,
                    Kind.CASH,
                    300,
                    new BigDecimal("3.99"),
                    48,
                    700,
                    400);

            assertThat(cash.checked().fuelPrice()).isEqualTo(new BigDecimal("1.800"));
        }

        @Test
        void settingsRanges() {
            CarSettings km = new CarSettings(
                    999,
                    72,
                    new BigDecimal("1.8"),
                    new BigDecimal("0.35"),
                    BigDecimal.ZERO,
                    Kind.CASH,
                    0,
                    BigDecimal.ZERO,
                    48,
                    0,
                    400);

            assertThatThrownBy(km::checked).extracting("field").isEqualTo("kmPerYear");
        }

        @Test
        void driveFieldsRequiredAndOthersDropped() {
            assertThatThrownBy(() -> car().fuel(null).build().checked(Map.of()))
                    .extracting("field")
                    .isEqualTo("fuelConsumption");
            assertThatThrownBy(() -> car().drive(Drive.PLUGIN_HYBRID)
                            .electric("18.0")
                            .build()
                            .checked(Map.of()))
                    .extracting("field")
                    .isEqualTo("electricSharePercent");

            CarCandidate electric = car().drive(Drive.ELECTRIC)
                    .electric("17")
                    .tank(50)
                    .share(40)
                    .build()
                    .checked(Map.of());

            assertThat(electric.fuelConsumption()).isNull();
            assertThat(electric.tankLiters()).isNull();
            assertThat(electric.electricSharePercent()).isNull();
            assertThat(electric.electricConsumption()).isEqualTo(new BigDecimal("17.0"));
        }

        @Test
        void consumptionHasOneDecimal() {
            assertThatThrownBy(() -> car().fuel("6.25").build().checked(Map.of()))
                    .hasMessage("Der Verbrauch hat höchstens 1 Nachkommastelle.");
        }

        @Test
        void atMostTenExtraLines() {
            List<CarCandidate.CostItem> eleven = new ArrayList<>();
            for (int i = 0; i < 11; i++) {
                eleven.add(new CarCandidate.CostItem("Posten " + i, Money.ZERO));
            }

            assertThatThrownBy(() -> car().items(eleven).build().checked(Map.of()))
                    .extracting("field")
                    .isEqualTo("costItems");
            assertThat(car().items(eleven.subList(0, 10))
                            .build()
                            .checked(Map.of())
                            .costItems())
                    .hasSize(10);
        }

        @Test
        void customValuesMatchTheirField() {
            Map<Long, CarCustomField> fields = Map.of(
                    1L, new CarCustomField(1L, "Anhängelast", CarCustomField.Kind.NUMBER, "kg"),
                    2L, new CarCustomField(2L, "Farbe", CarCustomField.Kind.TEXT, null));
            CarCandidate car = car().values(List.of(
                            new CarCandidate.CustomValue(1L, new BigDecimal("1500"), "ignored"),
                            new CarCandidate.CustomValue(2L, null, "  Blau "),
                            new CarCandidate.CustomValue(3L, null, "x")))
                    .build();

            assertThatThrownBy(() -> car.checked(fields)).extracting("field").isEqualTo("customValues[2].fieldId");

            CarCandidate ok = car().values(List.of(
                            new CarCandidate.CustomValue(1L, new BigDecimal("1500"), "ignored"),
                            new CarCandidate.CustomValue(2L, null, "  Blau ")))
                    .build()
                    .checked(fields);
            assertThat(ok.customValues())
                    .containsExactly(
                            new CarCandidate.CustomValue(1L, new BigDecimal("1500.00"), null),
                            new CarCandidate.CustomValue(2L, null, "Blau"));
        }

        @Test
        void customFieldList() {
            List<CarCustomField> many = new ArrayList<>();
            for (int i = 0; i < 21; i++) {
                many.add(new CarCustomField(null, "Feld " + i, CarCustomField.Kind.TEXT, null));
            }
            assertThatThrownBy(() -> CarCustomField.check(many, Map.of()))
                    .extracting("field")
                    .isEqualTo("fields");
            assertThat(CarCustomField.check(many.subList(0, 20), Map.of())).hasSize(20);

            assertThatThrownBy(() -> CarCustomField.check(
                            List.of(
                                    new CarCustomField(null, "Farbe", CarCustomField.Kind.TEXT, null),
                                    new CarCustomField(null, "FARBE ", CarCustomField.Kind.TEXT, null)),
                            Map.of()))
                    .extracting("field")
                    .isEqualTo("fields[1].name");

            CarCustomField stored = new CarCustomField(5L, "Garantie", CarCustomField.Kind.NUMBER, "Jahre");
            assertThatThrownBy(() -> CarCustomField.check(
                            List.of(new CarCustomField(5L, "Garantie", CarCustomField.Kind.TEXT, null)),
                            Map.of(5L, stored)))
                    .extracting("field")
                    .isEqualTo("fields[0].kind");
        }

        @Test
        void duplicateAppendsKopie() {
            CarCandidate copy = car().variant("GTI").archived(true).build().duplicate();

            assertThat(copy.variant()).isEqualTo("GTI (Kopie)");
            assertThat(copy.archived()).isFalse();
            assertThat(copy.id()).isNull();
            assertThat(car().build().duplicate().variant()).isEqualTo("(Kopie)");
        }
    }

    // --- helpers -----------------------------------------------------------------------------------------------------

    private static CarCost cost(CarCandidate car, CarSettings settings) {
        return CarCost.compute(
                car.checked(Map.of(1L, new CarCustomField(1L, "Anhängelast", CarCustomField.Kind.NUMBER, "kg"))),
                settings.checked());
    }

    private static Money line(CarCost cost, LineKind kind) {
        return cost.breakdown().stream()
                .filter(l -> l.kind() == kind)
                .findFirst()
                .orElseThrow()
                .amount();
    }

    private static Money euros(String value) {
        return Money.ofCents(new BigDecimal(value).movePointRight(2).longValueExact());
    }

    private static CarSettings settings(Kind standard, String opportunityRate) {
        return withOpportunity(
                new CarSettings(
                        15_000,
                        72,
                        new BigDecimal("1.800"),
                        new BigDecimal("0.350"),
                        BigDecimal.ZERO,
                        standard,
                        200,
                        new BigDecimal("3.990"),
                        48,
                        350,
                        400),
                opportunityRate);
    }

    private static CarSettings withOpportunity(CarSettings s, String rate) {
        return new CarSettings(
                s.kmPerYear(),
                s.holdingMonths(),
                s.fuelPrice(),
                s.electricityPrice(),
                new BigDecimal(rate),
                s.defaultAcquisition(),
                s.defaultDownPaymentPermille(),
                s.defaultInterestRate(),
                s.defaultTermMonths(),
                s.defaultBalloonPermille(),
                s.defaultResalePermille());
    }

    static CarBuilder car() {
        return new CarBuilder();
    }

    /** A combustion car for 30.000 € with 6,0 l/100 km and 1.200 € running costs per year. */
    static final class CarBuilder {
        private String variant;
        private boolean archived;
        private Money price = euros("30000.00");
        private Drive drive = Drive.COMBUSTION;
        private BigDecimal fuel = new BigDecimal("6.0");
        private BigDecimal electric;
        private Integer share;
        private Integer tank;
        private BigDecimal battery;
        private Money insurance = euros("600.00");
        private CarAcquisition acquisition = new Standard(null);
        private List<CarCandidate.CostItem> items = List.of();
        private List<CarCandidate.CustomValue> values = List.of();

        CarBuilder variant(String v) {
            variant = v;
            return this;
        }

        CarBuilder archived(boolean a) {
            archived = a;
            return this;
        }

        CarBuilder price(String euros) {
            price = euros(euros);
            return this;
        }

        CarBuilder drive(Drive d) {
            drive = d;
            if (d == Drive.ELECTRIC) {
                fuel = null;
            }
            return this;
        }

        CarBuilder fuel(String f) {
            fuel = f == null ? null : new BigDecimal(f);
            return this;
        }

        CarBuilder electric(String e) {
            electric = new BigDecimal(e);
            return this;
        }

        CarBuilder share(int s) {
            share = s;
            return this;
        }

        CarBuilder tank(int t) {
            tank = t;
            return this;
        }

        CarBuilder battery(String b) {
            battery = new BigDecimal(b);
            return this;
        }

        CarBuilder insurance(long cents) {
            insurance = Money.ofCents(cents);
            return this;
        }

        CarBuilder acquisition(CarAcquisition a) {
            acquisition = a;
            return this;
        }

        CarBuilder items(List<CarCandidate.CostItem> i) {
            items = i;
            return this;
        }

        CarBuilder values(List<CarCandidate.CustomValue> v) {
            values = v;
            return this;
        }

        CarCandidate build() {
            return new CarCandidate(
                    null,
                    "VW",
                    "Golf",
                    variant,
                    "Autohaus Beispiel",
                    null,
                    CarCandidate.Condition.NEW,
                    null,
                    null,
                    archived,
                    null,
                    150,
                    CarCandidate.Transmission.AUTOMATIC,
                    CarCandidate.Body.COMPACT,
                    tank,
                    battery,
                    380,
                    price,
                    drive,
                    fuel,
                    electric,
                    share,
                    insurance,
                    euros("120.00"),
                    euros("480.00"),
                    acquisition,
                    items,
                    values);
        }
    }
}
