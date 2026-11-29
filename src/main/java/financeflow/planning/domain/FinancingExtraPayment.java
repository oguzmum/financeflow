package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.time.LocalDate;

/** A one-off special repayment (Sondertilgung, ADR-0010 §2.5): the installment stays, the term gets shorter. */
public record FinancingExtraPayment(LocalDate dueDate, Money amount) {

    public FinancingExtraPayment {
        require(dueDate != null, "Das Datum der Sondertilgung fehlt.");
        require(amount != null && amount.isPositive(), "Die Sondertilgung muss größer als 0 sein.");
    }
}
