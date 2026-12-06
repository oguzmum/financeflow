package financeflow.reporting;

/**
 * One value of a {@link PeriodReport} or of the period statistics, for the drill-down (WP-54). {@code null} fields mean
 * "all"; at most one of cost type, main category and category picks the row.
 *
 * @param year one year of the period, or {@code null} for the whole period
 */
public record PeriodCell(
        ReportKind kind,
        Scope scope,
        Period period,
        Integer year,
        CostType costType,
        Long mainCategoryId,
        Long categoryId) {

    /** @throws InvalidStatisticsRequest for a year outside the period */
    public PeriodCell {
        if (year != null && !period.contains(year)) {
            throw new InvalidStatisticsRequest(
                    year + " liegt nicht im Zeitraum " + period.from() + "–" + period.to() + ".");
        }
    }
}
