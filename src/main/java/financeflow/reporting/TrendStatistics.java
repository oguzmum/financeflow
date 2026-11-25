package financeflow.reporting;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;

/**
 * Monthly sums of one category (or a whole kind) with the moving 12-month average (FR-IE-6).
 *
 * @param categoryId {@code null} for all categories of the kind
 * @param cutoff today: the running month counts up to here
 * @param months oldest first
 * @param years calendar years that lie in the range from their start, newest first
 */
public record TrendStatistics(
        ReportKind kind,
        Scope scope,
        Long categoryId,
        TrendRange range,
        LocalDate cutoff,
        List<Month> months,
        Summary summary,
        List<YearSum> years) {

    public TrendStatistics {
        months = List.copyOf(months);
        years = List.copyOf(years);
    }

    /**
     * @param movingAverage mean of this and the 11 previous months, {@code null} with less history and for the
     *     running month
     * @param current the running month
     */
    public record Month(int year, int month, Money sum, Money movingAverage, boolean current) {}

    /** Over the full months of the range; {@code average}, {@code highest}, {@code lowest} are null without one. */
    public record Summary(int fullMonths, Money average, Month highest, Month lowest) {}

    public record YearSum(int year, Money sum, boolean current) {}
}
