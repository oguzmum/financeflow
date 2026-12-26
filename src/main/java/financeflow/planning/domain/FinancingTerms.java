package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Interest rate and installment of a financing from {@code validFrom} on, until the next version (ADR-0010 §1).
 *
 * @param interestRate % p.a., at most 3 decimals, ≥ 0
 * @param installment ≥ 0; 0 only for a one-off payment ({@link Financing#isOneOff})
 * @param assumed an assumed follow-up rate after the fixed-rate period, not a contract figure
 */
public record FinancingTerms(LocalDate validFrom, BigDecimal interestRate, Money installment, boolean assumed) {

    /** The highest rate accepted; anything above is a typo. */
    public static final BigDecimal MAX_RATE = new BigDecimal("30");

    public FinancingTerms {
        require(validFrom != null, "Das Datum „gültig ab“ fehlt.");
        require(interestRate != null, "Der Sollzins fehlt.");
        require(interestRate.signum() >= 0, "Der Sollzins darf nicht negativ sein.");
        require(interestRate.compareTo(MAX_RATE) <= 0, "Der Sollzins darf höchstens 30 % sein.");
        require(interestRate.stripTrailingZeros().scale() <= 3, "Der Sollzins hat höchstens 3 Nachkommastellen.");
        require(installment != null && !installment.isNegative(), "Die Rate darf nicht negativ sein.");
        interestRate = interestRate.setScale(3);
    }
}
