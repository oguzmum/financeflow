package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.time.LocalDate;

/** The remaining debt on {@code date} from the bank statement; the schedule restarts from it (ADR-0010 §2.1). */
public record BalanceCheck(LocalDate date, Money remaining) {

    public BalanceCheck {
        require(date != null, "Der Stichtag fehlt.");
        require(remaining != null && !remaining.isNegative(), "Die Restschuld darf nicht negativ sein.");
    }
}
