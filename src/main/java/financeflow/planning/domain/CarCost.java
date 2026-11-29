package financeflow.planning.domain;

import financeflow.planning.domain.CarAcquisition.Cash;
import financeflow.planning.domain.CarAcquisition.Financed;
import financeflow.planning.domain.CarAcquisition.Kind;
import financeflow.planning.domain.CarAcquisition.Leased;
import financeflow.planning.domain.CarAcquisition.Standard;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * The computed costs of one candidate car (WP-47, FR-CAR-2), nothing of it stored. All intermediate values are exact
 * decimals in cents; every shown amount is rounded half-up to cents once (ADR-0001 §6). {@code M} = the holding
 * period, for leasing its term.
 *
 * <ul>
 *   <li><b>Standard</b> resolves to the settings: cash with resale % × price, or financing with down payment, rate,
 *       term, balloon and resale from the % of the settings (each amount rounded once).
 *   <li><b>Energy per month</b> = km per year / 12 / 100 × consumption × price; plug-in mixed by the electric share.
 *   <li><b>Cash:</b> loss in value = price − resale; opportunity interest = price × rate × M / 12 (simple interest).
 *   <li><b>Financing:</b> annuity with balloon {@code R = (L·q^T − B)·m / (q^T − 1)} (or the offer's rate); interest
 *       = the sum of the ADR-0010 §2 schedule (the same code as financings), whose last payment is the balloon;
 *       opportunity interest on the down payment.
 *   <li><b>Leasing:</b> special payment + rate × T + fees + excess km; opportunity interest on the special payment.
 *   <li><b>Full cost per month</b> = (loss in value or leasing + interest + opportunity) / M + fixed + energy. The
 *       breakdown lines add up to it exactly (largest remainder, like {@link Money#allocate}).
 * </ul>
 *
 * @param acquisitionUsed the kind actually calculated: {@code CASH}, {@code FINANCING} or {@code LEASING}
 * @param standard whether the standard purchase of the settings was used
 * @param standardTerms the standard's terms as text ("Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate"), or null
 * @param months {@code M}, the months the capital costs are spread over
 * @param installment financing: the rate paid (the offer's or the computed one)
 * @param computedInstallment financing: the annuity computed from the figures
 * @param totalInterest financing: interest over the whole term
 * @param lossInValue cash and financing: price − resale value
 * @param leasingCost leasing: everything paid for the leasing
 * @param opportunityInterest total over {@code M}; 0 at an Alternativzins of 0
 * @param resaleValue cash and financing
 * @param fixedPerMonth insurance, tax, maintenance and extra lines
 * @param breakdown per month, adding up to {@code fullCostPerMonth}
 * @param oneOffs amounts paid once (price, down payment, special payment, fees, balloon, excess km)
 */
public record CarCost(
        Kind acquisitionUsed,
        boolean standard,
        String standardTerms,
        int months,
        Money fullCostPerMonth,
        Money fromAccountPerMonth,
        Money costPerKm,
        CarCandidate.Range range,
        List<String> hints,
        Money installment,
        Money computedInstallment,
        Money totalInterest,
        Money lossInValue,
        Money leasingCost,
        Money opportunityInterest,
        Money resaleValue,
        Money energyPerMonth,
        Money fixedPerMonth,
        List<Line> breakdown,
        List<OneOff> oneOffs) {

    public static final String TERM_HINT = "Laufzeit ≠ Haltedauer: Zinsen der ganzen Laufzeit eingerechnet";

    public enum LineKind {
        LOSS_IN_VALUE,
        LEASING,
        INTEREST,
        OPPORTUNITY,
        INSURANCE,
        TAX,
        MAINTENANCE,
        ENERGY,
        EXTRA
    }

    /** One cost type per month (FR-CAR-2). */
    public record Line(LineKind kind, String label, Money amount) {}

    public enum OneOffKind {
        PURCHASE,
        DOWN_PAYMENT,
        SPECIAL_PAYMENT,
        FEES,
        BALLOON,
        EXCESS_KM
    }

    /** @param month 0 = at the start, otherwise the month it is paid in (balloon, excess km at the end) */
    public record OneOff(OneOffKind kind, String label, Money amount, int month) {}

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final LocalDate ANCHOR = LocalDate.of(2000, 1, 1);
    /** Insurance, tax, maintenance: always there, before the energy line. */
    private static final int FIXED_TYPES = 3;

    /**
     * Computes the costs of a checked car with the settings.
     *
     * @throws CarCostViolation if the financing's rate doesn't cover the first month's interest, or the balloon isn't
     *     below the loan
     */
    public static CarCost compute(CarCandidate car, CarSettings settings) {
        Money price = car.price();
        boolean standard = car.acquisition() instanceof Standard;
        CarAcquisition acquisition = resolve(car.acquisition(), price, settings);
        List<String> hints = new ArrayList<>();
        BigDecimal rate = settings.opportunityRate();

        BigDecimal energy = energyPerMonth(car, settings);
        List<Line> fixedLines = new ArrayList<>();
        List<BigDecimal> fixedExact = new ArrayList<>();
        addFixed(fixedLines, fixedExact, LineKind.INSURANCE, "Versicherung", car.insurancePerYear());
        addFixed(fixedLines, fixedExact, LineKind.TAX, "Steuer", car.taxPerYear());
        addFixed(fixedLines, fixedExact, LineKind.MAINTENANCE, "Wartung & Reifen", car.maintenancePerYear());
        for (CarCandidate.CostItem item : car.costItems()) {
            addFixed(fixedLines, fixedExact, LineKind.EXTRA, item.name(), item.amountPerYear());
        }
        BigDecimal fixed = fixedExact.stream().reduce(BigDecimal.ZERO, BigDecimal::add);

        List<LineKind> kinds = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<BigDecimal> exact = new ArrayList<>();
        List<OneOff> oneOffs = new ArrayList<>();
        Money installment = null;
        Money computedInstallment = null;
        Money totalInterest = null;
        Money lossInValue = null;
        Money leasingCost = null;
        Money resale = null;
        BigDecimal opportunity;
        BigDecimal fromAccount;
        int months;
        Kind used;

        switch (acquisition) {
            case Cash cash -> {
                used = Kind.CASH;
                months = settings.holdingMonths();
                resale = cash.resaleValue();
                lossInValue = price.minus(resale);
                opportunity = simpleInterest(price, rate, months);
                add(kinds, labels, exact, LineKind.LOSS_IN_VALUE, "Wertverlust", per(lossInValue, months));
                oneOffs.add(new OneOff(OneOffKind.PURCHASE, "Kaufpreis", price, 0));
                fromAccount = fixed.add(energy);
            }
            case Financed f -> {
                used = Kind.FINANCING;
                months = settings.holdingMonths();
                Money loan = price.minus(f.downPayment());
                CarCostViolation.require(
                        f.balloon().compareTo(loan) < 0,
                        "acquisition.balloon",
                        "Die Schlussrate muss kleiner sein als der finanzierte Betrag (Preis − Anzahlung).");
                computedInstallment = annuity(loan, f.interestRate(), f.termMonths(), f.balloon());
                installment = f.installmentOverride() != null ? f.installmentOverride() : computedInstallment;
                Money firstInterest = FinancingSchedule.interest(loan, f.interestRate());
                CarCostViolation.require(
                        installment.compareTo(firstInterest) > 0,
                        f.installmentOverride() != null
                                ? "acquisition.installmentOverride"
                                : "acquisition.interestRate",
                        "Rate deckt die Zinsen nicht: im ersten Monat sind "
                                + financeflow.shared.MoneyFormat.format(firstInterest) + " Zinsen fällig.");
                FinancingSchedule schedule = schedule(loan, f.interestRate(), f.termMonths(), installment);
                totalInterest = schedule.totalInterest();
                resale = f.resaleValue();
                lossInValue = price.minus(resale);
                opportunity = simpleInterest(f.downPayment(), rate, months);
                add(kinds, labels, exact, LineKind.LOSS_IN_VALUE, "Wertverlust", per(lossInValue, months));
                add(kinds, labels, exact, LineKind.INTEREST, "Zinsen", per(totalInterest, months));
                if (f.downPayment().isPositive()) {
                    oneOffs.add(new OneOff(OneOffKind.DOWN_PAYMENT, "Anzahlung", f.downPayment(), 0));
                }
                schedule.balloon()
                        .filter(row -> f.balloon().isPositive())
                        .ifPresent(row -> oneOffs.add(new OneOff(
                                OneOffKind.BALLOON,
                                "Schlussrate",
                                row.payment(),
                                schedule.rows().size())));
                if (f.termMonths() != months) {
                    hints.add(TERM_HINT);
                }
                fromAccount = cents(installment).add(fixed).add(energy);
            }
            case Leased l -> {
                used = Kind.LEASING;
                months = l.termMonths();
                int excessKm = Math.max(0, settings.kmPerYear() - l.kmLimitPerYear());
                BigDecimal excess = BigDecimal.valueOf(excessKm)
                        .multiply(BigDecimal.valueOf(months))
                        .multiply(l.excessKmPrice())
                        .multiply(HUNDRED)
                        .divide(TWELVE, MC);
                BigDecimal leasing = cents(l.specialPayment())
                        .add(cents(l.monthlyRate()).multiply(BigDecimal.valueOf(months)))
                        .add(cents(l.fees()))
                        .add(excess);
                leasingCost = round(leasing);
                opportunity = simpleInterest(l.specialPayment(), rate, months);
                add(kinds, labels, exact, LineKind.LEASING, "Leasing", leasing.divide(BigDecimal.valueOf(months), MC));
                if (l.specialPayment().isPositive()) {
                    oneOffs.add(new OneOff(OneOffKind.SPECIAL_PAYMENT, "Sonderzahlung", l.specialPayment(), 0));
                }
                if (l.fees().isPositive()) {
                    oneOffs.add(new OneOff(OneOffKind.FEES, "Gebühren", l.fees(), 0));
                }
                if (excess.signum() > 0) {
                    oneOffs.add(new OneOff(OneOffKind.EXCESS_KM, "Mehrkilometer", round(excess), months));
                }
                fromAccount = cents(l.monthlyRate()).add(fixed).add(energy);
            }
            case Standard s -> throw new IllegalStateException("standard is resolved above");
        }

        if (rate.signum() > 0) {
            add(
                    kinds,
                    labels,
                    exact,
                    LineKind.OPPORTUNITY,
                    "Entgangene Zinsen",
                    opportunity.divide(BigDecimal.valueOf(months), MC));
        }
        // insurance, tax, maintenance, then energy, then the extra lines
        for (int i = 0; i < fixedLines.size(); i++) {
            if (i == FIXED_TYPES) {
                add(kinds, labels, exact, LineKind.ENERGY, "Energie", energy);
            }
            add(
                    kinds,
                    labels,
                    exact,
                    fixedLines.get(i).kind(),
                    fixedLines.get(i).label(),
                    fixedExact.get(i));
        }
        if (fixedLines.size() == FIXED_TYPES) {
            add(kinds, labels, exact, LineKind.ENERGY, "Energie", energy);
        }

        BigDecimal fullExact = exact.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        Money full = round(fullExact);
        List<Money> amounts = allocate(exact, full);
        List<Line> breakdown = IntStream.range(0, exact.size())
                .mapToObj(i -> new Line(kinds.get(i), labels.get(i), amounts.get(i)))
                .toList();
        Money perKm = round(fullExact.multiply(TWELVE).divide(BigDecimal.valueOf(settings.kmPerYear()), MC));

        return new CarCost(
                used,
                standard,
                standard ? settings.standardText() : null,
                months,
                full,
                round(fromAccount),
                perKm,
                car.range(),
                List.copyOf(hints),
                installment,
                computedInstallment,
                totalInterest,
                lossInValue,
                leasingCost,
                round(opportunity),
                resale,
                round(energy),
                round(fixed),
                breakdown,
                List.copyOf(oneOffs));
    }

    /** The standard purchase of the settings for this price, or the car's own offer (resale filled from the %). */
    static CarAcquisition resolve(CarAcquisition acquisition, Money price, CarSettings settings) {
        return switch (acquisition) {
            case Standard s -> {
                Money resale =
                        s.resaleValue() != null ? s.resaleValue() : share(price, settings.defaultResalePermille());
                yield settings.defaultAcquisition() == Kind.CASH
                        ? new Cash(resale)
                        : new Financed(
                                share(price, settings.defaultDownPaymentPermille()),
                                settings.defaultInterestRate(),
                                settings.defaultTermMonths(),
                                share(price, settings.defaultBalloonPermille()),
                                null,
                                resale);
            }
            case Cash c ->
                new Cash(c.resaleValue() != null ? c.resaleValue() : share(price, settings.defaultResalePermille()));
            case Financed f ->
                new Financed(
                        f.downPayment(),
                        f.interestRate(),
                        f.termMonths(),
                        f.balloon(),
                        f.installmentOverride(),
                        f.resaleValue() != null ? f.resaleValue() : share(price, settings.defaultResalePermille()));
            case Leased l -> l;
        };
    }

    /**
     * The annuity with a balloon payment, {@code R = (L·q^T − B)·m / (q^T − 1)} with {@code m} = rate / 12 and {@code
     * q = 1 + m}; at 0 % {@code (L − B) / T}. Rounded half-up to cents.
     */
    public static Money annuity(Money loan, BigDecimal ratePercent, int months, Money balloon) {
        BigDecimal l = cents(loan);
        BigDecimal b = cents(balloon);
        if (ratePercent.signum() == 0) {
            return round(l.subtract(b).divide(BigDecimal.valueOf(months), MC));
        }
        BigDecimal m = ratePercent.divide(BigDecimal.valueOf(1200), MC);
        BigDecimal qt = BigDecimal.ONE.add(m).pow(months, MC);
        return round(l.multiply(qt).subtract(b).multiply(m).divide(qt.subtract(BigDecimal.ONE), MC));
    }

    /**
     * The ADR-0010 §2 schedule of a car financing, with the same code as a stored financing: the last due date is month
     * {@code months}, so the last payment is the balloon including any rest.
     */
    static FinancingSchedule schedule(Money loan, BigDecimal ratePercent, int months, Money installment) {
        Financing financing = new Financing(
                0,
                "Autofinanzierung",
                0,
                0,
                loan,
                ANCHOR,
                ANCHOR.plusMonths(months - 1L),
                LocalDate.MAX,
                null,
                null,
                List.of(new FinancingTerms(ANCHOR, ratePercent, installment, false)),
                List.of(),
                List.of());
        try {
            return financing.schedule(Map.of());
        } catch (FinancingRuleViolation e) {
            throw new CarCostViolation("acquisition.installmentOverride", e.getMessage());
        }
    }

    private static Money share(Money price, int permille) {
        return round(cents(price).multiply(BigDecimal.valueOf(permille)).divide(THOUSAND, MC));
    }

    /** amount × rate % × months / 12, simple interest, in exact cents. */
    private static BigDecimal simpleInterest(Money amount, BigDecimal ratePercent, int months) {
        return cents(amount)
                .multiply(ratePercent)
                .multiply(BigDecimal.valueOf(months))
                .divide(BigDecimal.valueOf(1200), MC);
    }

    private static BigDecimal energyPerMonth(CarCandidate car, CarSettings s) {
        BigDecimal perKm; // € per 100 km
        BigDecimal fuel =
                car.fuelConsumption() == null ? null : car.fuelConsumption().multiply(s.fuelPrice());
        BigDecimal electric = car.electricConsumption() == null
                ? null
                : car.electricConsumption().multiply(s.electricityPrice());
        switch (car.drive()) {
            case COMBUSTION -> perKm = fuel;
            case ELECTRIC -> perKm = electric;
            case PLUGIN_HYBRID -> {
                BigDecimal share =
                        BigDecimal.valueOf(car.electricSharePercent()).divide(HUNDRED, MC);
                perKm = share.multiply(electric)
                        .add(BigDecimal.ONE.subtract(share).multiply(fuel));
            }
            default -> throw new IllegalStateException();
        }
        // km / 12 / 100 × (consumption × price) €, in cents: × 100
        return BigDecimal.valueOf(s.kmPerYear()).multiply(perKm).divide(TWELVE, MC);
    }

    private static void addFixed(List<Line> lines, List<BigDecimal> exact, LineKind kind, String label, Money perYear) {
        lines.add(new Line(kind, label, Money.ZERO));
        exact.add(cents(perYear).divide(TWELVE, MC));
    }

    private static void add(
            List<LineKind> kinds,
            List<String> labels,
            List<BigDecimal> exact,
            LineKind kind,
            String label,
            BigDecimal value) {
        kinds.add(kind);
        labels.add(label);
        exact.add(value);
    }

    private static BigDecimal per(Money total, int months) {
        return cents(total).divide(BigDecimal.valueOf(months), MC);
    }

    private static BigDecimal cents(Money money) {
        return BigDecimal.valueOf(money.cents());
    }

    static Money round(BigDecimal cents) {
        return Money.ofCents(cents.setScale(0, RoundingMode.HALF_UP).longValueExact());
    }

    /**
     * Rounds the exact lines so they add up to {@code total}: each down to the cent, the leftover cents one each to the
     * lines with the largest remainder (ties: the larger line, then list order).
     */
    static List<Money> allocate(List<BigDecimal> exact, Money total) {
        long[] floors = new long[exact.size()];
        long sum = 0;
        for (int i = 0; i < exact.size(); i++) {
            floors[i] = exact.get(i).setScale(0, RoundingMode.FLOOR).longValueExact();
            sum += floors[i];
        }
        long leftover = total.cents() - sum;
        List<Integer> order = IntStream.range(0, exact.size())
                .boxed()
                .sorted(Comparator.<Integer, BigDecimal>comparing(
                                i -> exact.get(i).subtract(BigDecimal.valueOf(floors[i])))
                        .reversed()
                        .thenComparing(Comparator.<Integer, BigDecimal>comparing(exact::get)
                                .reversed()))
                .toList();
        for (int k = 0; k < leftover && k < order.size(); k++) {
            floors[order.get(k)]++;
        }
        List<Money> result = new ArrayList<>(exact.size());
        for (long cents : floors) {
            result.add(Money.ofCents(cents));
        }
        return result;
    }
}
