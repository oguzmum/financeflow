package financeflow.planning.domain;

import static financeflow.planning.domain.CarCostViolation.require;

import financeflow.shared.Money;
import java.math.BigDecimal;

/**
 * How a candidate car is paid for (WP-47): a sum type, stored in one table with a {@code CHECK} per kind. Only the
 * fields of the chosen kind exist; the others are {@code NULL} in the database.
 */
public sealed interface CarAcquisition {

    /** The highest interest rate accepted, as for financings (WP-42). */
    BigDecimal MAX_RATE = new BigDecimal("30");

    enum Kind {
        STANDARD,
        CASH,
        FINANCING,
        LEASING
    }

    Kind kind();

    /** Checks the fields against the car's price; returns them normalized. */
    CarAcquisition checked(Money price);

    /**
     * The standard purchase of the settings, resolved at calculation time.
     *
     * @param resaleValue optional override of the standard resale %
     */
    record Standard(Money resaleValue) implements CarAcquisition {
        @Override
        public Kind kind() {
            return Kind.STANDARD;
        }

        @Override
        public CarAcquisition checked(Money price) {
            checkResale(resaleValue, price);
            return this;
        }
    }

    /** @param resaleValue optional, else the standard resale % */
    record Cash(Money resaleValue) implements CarAcquisition {
        @Override
        public Kind kind() {
            return Kind.CASH;
        }

        @Override
        public CarAcquisition checked(Money price) {
            checkResale(resaleValue, price);
            return this;
        }
    }

    /**
     * A dealer's financing offer.
     *
     * @param interestRate % p.a., ≥ 0, at most 3 decimals
     * @param balloon 0 = no balloon
     * @param installmentOverride the rate from the offer, {@code null} = the computed annuity
     * @param resaleValue optional, else the standard resale %
     */
    record Financed(
            Money downPayment,
            BigDecimal interestRate,
            Integer termMonths,
            Money balloon,
            Money installmentOverride,
            Money resaleValue)
            implements CarAcquisition {
        @Override
        public Kind kind() {
            return Kind.FINANCING;
        }

        @Override
        public CarAcquisition checked(Money price) {
            require(
                    downPayment != null && !downPayment.isNegative(),
                    "acquisition.downPayment",
                    "Die Anzahlung fehlt oder ist negativ.");
            require(
                    downPayment.compareTo(price) <= 0,
                    "acquisition.downPayment",
                    "Die Anzahlung ist höher als der Preis.");
            BigDecimal rate =
                    Decimals.check(interestRate, "acquisition.interestRate", "Der Zins", 3, BigDecimal.ZERO, MAX_RATE);
            require(
                    termMonths != null && termMonths >= 6 && termMonths <= 120,
                    "acquisition.termMonths",
                    "Die Laufzeit muss zwischen 6 und 120 Monaten liegen.");
            require(
                    balloon != null && !balloon.isNegative(),
                    "acquisition.balloon",
                    "Die Schlussrate fehlt oder ist negativ (0 = keine Schlussrate).");
            require(
                    balloon.compareTo(price.minus(downPayment)) < 0,
                    "acquisition.balloon",
                    "Die Schlussrate muss kleiner sein als der finanzierte Betrag (Preis − Anzahlung).");
            require(
                    installmentOverride == null || installmentOverride.isPositive(),
                    "acquisition.installmentOverride",
                    "Die Rate muss größer als 0 sein.");
            checkResale(resaleValue, price);
            return new Financed(downPayment, rate, termMonths, balloon, installmentOverride, resaleValue);
        }
    }

    /**
     * A leasing offer: no loss in value, no resale.
     *
     * @param specialPayment Sonderzahlung, ≥ 0
     * @param excessKmPrice €/km above the limit, at most 3 decimals
     * @param fees transfer, registration, return; one amount
     */
    record Leased(
            Money specialPayment,
            Money monthlyRate,
            Integer termMonths,
            Integer kmLimitPerYear,
            BigDecimal excessKmPrice,
            Money fees)
            implements CarAcquisition {
        @Override
        public Kind kind() {
            return Kind.LEASING;
        }

        @Override
        public CarAcquisition checked(Money price) {
            require(
                    specialPayment != null && !specialPayment.isNegative(),
                    "acquisition.specialPayment",
                    "Die Sonderzahlung fehlt oder ist negativ (0 = keine).");
            require(
                    monthlyRate != null && monthlyRate.isPositive(),
                    "acquisition.monthlyRate",
                    "Die Leasingrate muss größer als 0 sein.");
            require(
                    termMonths != null && termMonths >= 6 && termMonths <= 60,
                    "acquisition.termMonths",
                    "Die Laufzeit muss zwischen 6 und 60 Monaten liegen.");
            require(
                    kmLimitPerYear != null && kmLimitPerYear > 0 && kmLimitPerYear <= 200_000,
                    "acquisition.kmLimitPerYear",
                    "Die Freikilometer pro Jahr müssen zwischen 1 und 200.000 liegen.");
            BigDecimal excess = Decimals.check(
                    excessKmPrice,
                    "acquisition.excessKmPrice",
                    "Der Preis pro Mehrkilometer",
                    3,
                    BigDecimal.ZERO,
                    new BigDecimal("99.999"));
            require(
                    fees != null && !fees.isNegative(),
                    "acquisition.fees",
                    "Die Gebühren fehlen oder sind negativ (0 = keine).");
            return new Leased(specialPayment, monthlyRate, termMonths, kmLimitPerYear, excess, fees);
        }
    }

    private static void checkResale(Money resaleValue, Money price) {
        require(
                resaleValue == null || !resaleValue.isNegative(),
                "acquisition.resaleValue",
                "Der Restwert darf nicht negativ sein.");
        require(
                resaleValue == null || resaleValue.compareTo(price) <= 0,
                "acquisition.resaleValue",
                "Der Restwert darf nicht höher als der Preis sein.");
    }
}
