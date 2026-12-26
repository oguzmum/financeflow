package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * A one-off special repayment (Sondertilgung, ADR-0010 §2.5): the installment stays, the term gets shorter.
 *
 * @param fromPlan created by the financing's repayment plan and changed only with it (ADR-0015 §3)
 */
public record FinancingExtraPayment(LocalDate dueDate, Money amount, boolean fromPlan) {

    public FinancingExtraPayment {
        require(dueDate != null, "Das Datum der Sondertilgung fehlt.");
        require(amount != null && amount.isPositive(), "Die Sondertilgung muss größer als 0 sein.");
    }

    /** Entered by hand. */
    public FinancingExtraPayment(LocalDate dueDate, Money amount) {
        this(dueDate, amount, false);
    }
}
