package financeflow.reporting;

import java.util.List;

/**
 * The income or expenses view for one year and scope (FR-IE-1, FR-IE-2): month × category, with subtotals per main
 * category and per cost type, monthly totals and the year total. Every value is a sum of bookings that {@link
 * IncomeExpenseReport#cell} lists (FR-IE-4).
 *
 * @param groups expenses: fixed, then variable (empty groups left out); income: one group without cost type
 */
public record YearReport(int year, ReportKind kind, Scope scope, List<Group> groups, Amounts total) {

    public YearReport {
        groups = List.copyOf(groups);
    }

    /** @param costType {@code null} for income */
    public record Group(CostType costType, List<MainCategory> mains, Amounts subtotal) {

        public Group {
            mains = List.copyOf(mains);
        }
    }

    /** A main category with its rows; {@link #subtotal()} is the sum of the rows. */
    public record MainCategory(long id, String name, boolean archived, List<Row> rows, Amounts subtotal) {

        public MainCategory {
            rows = List.copyOf(rows);
        }
    }

    /**
     * A subcategory, or the main category's own bookings ("(ohne Unterkategorie)", ADR-0004 rule 13).
     *
     * @param categoryId the subcategory, or the main category for the "(ohne Unterkategorie)" row
     * @param name {@code null} for the "(ohne Unterkategorie)" row
     */
    public record Row(long categoryId, String name, boolean archived, Amounts amounts) {

        public boolean isMainItself() {
            return name == null;
        }
    }
}
