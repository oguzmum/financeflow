package financeflow.reporting;

import financeflow.shared.Money;
import java.math.BigDecimal;

/**
 * Income, expenses and what is left of one year (FR-IE-6). The savings rate ("Ergebnisquote" for the business scope)
 * is income − expenses only: transfers into the brokerage are not "saving" here.
 *
 * @param rate (income − expense) ÷ income in percent, {@code null} when income is not positive
 * @param current the running year, counted up to today
 */
public record SavingsRateYear(int year, Money income, Money expense, BigDecimal rate, boolean current) {

    public Money result() {
        return income.minus(expense);
    }
}
