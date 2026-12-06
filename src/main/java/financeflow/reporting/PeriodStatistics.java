package financeflow.reporting;

import financeflow.reporting.YearStatistics.Shares;
import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Key figures, year totals and shares of a {@link Period} for one scope (WP-54), both kinds. Sums count up to {@link
 * #cutoff()}; averages only over full months.
 *
 * @param current the period contains the current year
 * @param months the Ø basis: full months from the scope's first booking (or the period's start) to the month before
 *     the running one (or the period's end)
 * @param savingsRate (income − expenses) ÷ income over the period in percent, {@code null} without income
 * @param years one row per year of the period up to the current year, oldest first
 */
public record PeriodStatistics(
        Period period,
        Scope scope,
        LocalDate cutoff,
        boolean current,
        int months,
        Figure income,
        Figure expense,
        Figure fixed,
        Figure variable,
        BigDecimal savingsRate,
        List<SavingsRateYear> years,
        Shares expenseShares,
        Shares incomeShares) {

    public PeriodStatistics {
        years = List.copyOf(years);
    }

    /**
     * @param sum up to the cut-off, the running month included
     * @param average sum of the full months ÷ {@code months}; {@code null} without a full month
     * @param yearAverage {@code average × 12}
     */
    public record Figure(Money sum, Money average, Money yearAverage) {}
}
