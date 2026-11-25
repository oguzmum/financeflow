package financeflow.planning.domain;

import financeflow.shared.Money;
import java.time.LocalDate;

/** The amount of a standing order from {@code validFrom} on, until the next version (ADR-0009 §1). */
public record AmountVersion(LocalDate validFrom, Money amount) {

    public AmountVersion {
        StandingOrderRuleViolation.require(validFrom != null, "Das Datum „gültig ab“ fehlt.");
        StandingOrderRuleViolation.require(amount != null && amount.isPositive(), "Der Betrag muss größer als 0 sein.");
    }
}
