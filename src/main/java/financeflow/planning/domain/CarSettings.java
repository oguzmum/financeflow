package financeflow.planning.domain;

import static financeflow.planning.domain.CarCostViolation.require;

import java.math.BigDecimal;

/**
 * The comparison parameters of the car cost calculator (WP-47), the one stored row: usage and prices for all cars, and
 * the standard purchase every car without its own dealer offer uses. Percentages of the standard are ‰ (200 = 20,0 %).
 *
 * @param fuelPrice €/l, at most 3 decimals
 * @param electricityPrice €/kWh, at most 3 decimals
 * @param opportunityRate "Alternativzins", % p.a., 0–15, at most 2 decimals
 * @param defaultAcquisition {@code CASH} or {@code FINANCING}
 * @param defaultInterestRate % p.a., 0–30, at most 3 decimals
 * @param defaultBalloonPermille of the price
 * @param defaultResalePermille estimated value after the holding period, of the price
 */
public record CarSettings(
        int kmPerYear,
        int holdingMonths,
        BigDecimal fuelPrice,
        BigDecimal electricityPrice,
        BigDecimal opportunityRate,
        CarAcquisition.Kind defaultAcquisition,
        int defaultDownPaymentPermille,
        BigDecimal defaultInterestRate,
        int defaultTermMonths,
        int defaultBalloonPermille,
        int defaultResalePermille) {

    public static final CarSettings DEFAULTS = new CarSettings(
            15_000,
            72,
            new BigDecimal("1.800"),
            new BigDecimal("0.350"),
            new BigDecimal("0.00"),
            CarAcquisition.Kind.FINANCING,
            200,
            new BigDecimal("3.990"),
            48,
            350,
            400);

    private static final BigDecimal MAX_PRICE = new BigDecimal("99.999");

    /**
     * Checks every field and that the standard financing works for any price: the balloon must stay below the loan
     * (balloon % &lt; 100 % − down payment %), otherwise no installment pays it off.
     *
     * @return the settings with normalized scales
     * @throws CarCostViolation for the first wrong field
     */
    public CarSettings checked() {
        require(
                kmPerYear >= 1_000 && kmPerYear <= 100_000,
                "kmPerYear",
                "Die km pro Jahr müssen zwischen 1.000 und 100.000 liegen.");
        require(
                holdingMonths >= 12 && holdingMonths <= 180,
                "holdingMonths",
                "Die Haltedauer muss zwischen 12 und 180 Monaten liegen.");
        BigDecimal fuel = Decimals.check(fuelPrice, "fuelPrice", "Der Spritpreis", 3, BigDecimal.ZERO, MAX_PRICE);
        BigDecimal electricity =
                Decimals.check(electricityPrice, "electricityPrice", "Der Strompreis", 3, BigDecimal.ZERO, MAX_PRICE);
        BigDecimal opportunity = Decimals.check(
                opportunityRate, "opportunityRate", "Der Alternativzins", 2, BigDecimal.ZERO, new BigDecimal("15"));
        require(
                defaultAcquisition == CarAcquisition.Kind.CASH || defaultAcquisition == CarAcquisition.Kind.FINANCING,
                "defaultAcquisition",
                "Bitte Bar oder Finanzierung als Standard wählen.");
        require(
                defaultDownPaymentPermille >= 0 && defaultDownPaymentPermille <= 1000,
                "defaultDownPaymentPermille",
                "Die Anzahlung muss zwischen 0 und 100 % liegen.");
        BigDecimal rate = Decimals.check(
                defaultInterestRate, "defaultInterestRate", "Der Zins", 3, BigDecimal.ZERO, CarAcquisition.MAX_RATE);
        require(
                defaultTermMonths >= 6 && defaultTermMonths <= 120,
                "defaultTermMonths",
                "Die Laufzeit muss zwischen 6 und 120 Monaten liegen.");
        require(
                defaultBalloonPermille >= 0 && defaultBalloonPermille <= 900,
                "defaultBalloonPermille",
                "Die Schlussrate muss zwischen 0 und 90 % liegen.");
        require(
                defaultResalePermille >= 0 && defaultResalePermille <= 1000,
                "defaultResalePermille",
                "Der Restwert muss zwischen 0 und 100 % liegen.");
        if (defaultAcquisition == CarAcquisition.Kind.FINANCING) {
            require(
                    defaultBalloonPermille < 1000 - defaultDownPaymentPermille,
                    "defaultBalloonPermille",
                    "Die Schlussrate muss kleiner sein als der finanzierte Betrag (100 % − Anzahlung).");
        }
        return new CarSettings(
                kmPerYear,
                holdingMonths,
                fuel,
                electricity,
                opportunity,
                defaultAcquisition,
                defaultDownPaymentPermille,
                rate,
                defaultTermMonths,
                defaultBalloonPermille,
                defaultResalePermille);
    }

    /** "Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate" or "Standard: bar, Restwert 40 %". */
    public String standardText() {
        if (defaultAcquisition == CarAcquisition.Kind.CASH) {
            return "Standard: bar, Restwert " + Decimals.permilleAsPercent(defaultResalePermille) + " %";
        }
        String balloon = defaultBalloonPermille == 0
                ? "ohne Schlussrate"
                : Decimals.permilleAsPercent(defaultBalloonPermille) + " % Schlussrate";
        return "Standard: " + Decimals.permilleAsPercent(defaultDownPaymentPermille) + " % an, "
                + Decimals.german(defaultInterestRate) + " %, " + defaultTermMonths + " M, " + balloon;
    }
}
