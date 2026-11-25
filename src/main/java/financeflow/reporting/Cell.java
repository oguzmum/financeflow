package financeflow.reporting;

import java.time.LocalDate;

/**
 * One cell of a {@link YearReport}, for the drill-down (FR-IE-4). {@code null} fields mean "all".
 *
 * @param month 1-12, or {@code null} for the year column
 * @param costType a cost-type subtotal
 * @param mainCategoryId a main-category subtotal
 * @param categoryId a row: the subcategory, or the main category itself for "(ohne Unterkategorie)"
 * @param until only bookings up to this day (a statistics value of the running year), or {@code null}
 */
public record Cell(
        ReportKind kind,
        Scope scope,
        int year,
        Integer month,
        CostType costType,
        Long mainCategoryId,
        Long categoryId,
        LocalDate until) {

    public Cell {
        if (month != null && (month < 1 || month > 12)) {
            throw new IllegalArgumentException("month must be 1-12: " + month);
        }
    }

    public Cell(
            ReportKind kind,
            Scope scope,
            int year,
            Integer month,
            CostType costType,
            Long mainCategoryId,
            Long categoryId) {
        this(kind, scope, year, month, costType, mainCategoryId, categoryId, null);
    }

    public static Cell total(ReportKind kind, Scope scope, int year, Integer month) {
        return new Cell(kind, scope, year, month, null, null, null);
    }

    public static Cell costType(ReportKind kind, Scope scope, int year, Integer month, CostType costType) {
        return new Cell(kind, scope, year, month, costType, null, null);
    }

    public static Cell main(ReportKind kind, Scope scope, int year, Integer month, long mainCategoryId) {
        return new Cell(kind, scope, year, month, null, mainCategoryId, null);
    }

    public static Cell row(ReportKind kind, Scope scope, int year, Integer month, long categoryId) {
        return new Cell(kind, scope, year, month, null, null, categoryId);
    }

    /** The same cell, counted only up to {@code day}. */
    public Cell until(LocalDate day) {
        return new Cell(kind, scope, year, month, costType, mainCategoryId, categoryId, day);
    }
}
