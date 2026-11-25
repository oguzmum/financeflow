package financeflow.reporting;

import financeflow.shared.Money;
import java.util.List;

/**
 * The income or expenses view for one year and scope (FR-IE-1, FR-IE-2): month × category, with subtotals per main
 * category and per cost type, monthly totals and the year total. Every value is a sum of bookings that {@link
 * IncomeExpenseReport#cell} lists (FR-IE-4), plus the planned wishlist line if {@link #planned()} is set (WP-48).
 *
 * @param groups expenses: fixed, then variable (empty groups left out); income: one group without cost type
 * @param planned the planned wishlist line included in this report, {@code null} if none
 */
public record YearReport(int year, ReportKind kind, Scope scope, List<Group> groups, Amounts total, Planned planned) {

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
     * A subcategory, or the main category's own bookings ("(ohne Unterkategorie)", ADR-0004 rule 13), or the planned
     * wishlist line.
     *
     * @param categoryId the subcategory, or the main category for the "(ohne Unterkategorie)" row; for the planned row
     *     the chosen wishlist category
     * @param name {@code null} for the "(ohne Unterkategorie)" row
     * @param planned the planned wishlist row ("Wunschliste (geplant)"): not bookings
     */
    public record Row(long categoryId, String name, boolean archived, Amounts amounts, boolean planned) {

        public Row(long categoryId, String name, boolean archived, Amounts amounts) {
            this(categoryId, name, archived, amounts, false);
        }

        public boolean isMainItself() {
            return name == null && !planned;
        }
    }

    /**
     * The planned wishlist line (WP-48): its amount is in the planned row, the main category, cost type and totals of
     * {@link #month()}, and the year column.
     *
     * @param costType of the main category ({@code null} only for income, which never has the line)
     */
    public record Planned(
            long categoryId, long mainCategoryId, CostType costType, int month, Money amount, List<PlannedItem> items) {

        public Planned {
            items = List.copyOf(items);
        }
    }

    /** One wish behind the planned line. */
    public record PlannedItem(long id, String name, Money countedPrice) {}
}
