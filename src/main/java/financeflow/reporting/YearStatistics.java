package financeflow.reporting;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Year Y against Y−1 for one kind and scope (FR-IE-6): key figures, comparison per category, monthly totals and
 * shares. Every sum is a sum of the bookings {@link IncomeExpenseReport#cell} lists for the same cell, cut off at
 * {@link #cutoff()}.
 *
 * @param current {@code year} is the current year and counts up to today only
 * @param cutoff the last day that counts
 * @param hasPrevious Y−1 has income or expenses in this scope
 */
public record YearStatistics(
        int year,
        ReportKind kind,
        Scope scope,
        boolean current,
        LocalDate cutoff,
        boolean hasPrevious,
        KeyFigures keyFigures,
        Comparison comparison,
        Monthly monthly,
        Shares shares) {

    /** A value in Y and Y−1. */
    public record Change(Money current, Money previous) {

        public Money change() {
            return current.minus(previous);
        }

        /** Change in percent of Y−1, one decimal; {@code null} when Y−1 is 0 (a new category). */
        public BigDecimal changePercent() {
            return Percent.of(change().cents(), Math.abs(previous.cents()));
        }
    }

    /**
     * Both kinds, whatever kind was asked. Ø per month = sum ÷ {@code months}.
     *
     * @param months the Ø basis of Y: 12 for a past year, the full months for the current year, fewer for the scope's
     *     first year (counted from its first booking)
     * @param savingsRate (income − expenses) ÷ income of Y in percent, {@code null} without income
     */
    public record KeyFigures(
            int months,
            int previousMonths,
            KeyFigure income,
            KeyFigure expense,
            KeyFigure fixed,
            KeyFigure variable,
            BigDecimal savingsRate,
            BigDecimal previousSavingsRate) {

        /** In percentage points, from the rounded rates; {@code null} if one is missing. */
        public BigDecimal savingsRateChange() {
            return savingsRate == null || previousSavingsRate == null
                    ? null
                    : savingsRate.subtract(previousSavingsRate);
        }
    }

    /** @param average {@code null} without a month basis */
    public record KeyFigure(Money sum, Money previousSum, Money average, Money previousAverage) {

        public Money averageChange() {
            return average == null || previousAverage == null ? null : average.minus(previousAverage);
        }
    }

    /**
     * @param mains with bookings in either year, largest absolute change first
     * @param costTypes expenses: fixed, then variable; empty for income
     */
    public record Comparison(List<ComparisonMain> mains, List<ComparisonCostType> costTypes, Change total) {

        public Comparison {
            mains = List.copyOf(mains);
            costTypes = List.copyOf(costTypes);
        }
    }

    /** @param rows subcategories and the main itself ("(ohne Unterkategorie)") with bookings, largest change first */
    public record ComparisonMain(
            long id, String name, boolean archived, CostType costType, Change values, List<ComparisonRow> rows) {

        public ComparisonMain {
            rows = List.copyOf(rows);
        }
    }

    /** @param name {@code null} for the "(ohne Unterkategorie)" row */
    public record ComparisonRow(long categoryId, String name, boolean archived, Change values) {}

    public record ComparisonCostType(CostType costType, Change values) {}

    /**
     * @param current monthly totals of Y, January first, up to the cut-off month
     * @param previous the 12 monthly totals of Y−1
     */
    public record Monthly(List<Money> current, List<Money> previous) {

        public Monthly {
            current = List.copyOf(current);
            previous = List.copyOf(previous);
        }
    }

    /** @param mains main categories with a sum in Y, largest first */
    public record Shares(Money total, List<MainShare> mains, List<CostTypeShare> costTypes) {

        public Shares {
            mains = List.copyOf(mains);
            costTypes = List.copyOf(costTypes);
        }
    }

    /** @param percent of the total's cents, one decimal */
    public record MainShare(long id, String name, CostType costType, Money amount, BigDecimal percent) {}

    public record CostTypeShare(CostType costType, Money amount, BigDecimal percent) {}
}
