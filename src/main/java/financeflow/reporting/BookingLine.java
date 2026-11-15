package financeflow.reporting;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * One booking behind a cell (FR-IE-4).
 *
 * @param categoryId the category booked on (subcategory, or the main category itself)
 * @param subcategory {@code null} if booked on the main category itself
 */
public record BookingLine(
        long id,
        LocalDate date,
        Money amount,
        long accountId,
        String account,
        long categoryId,
        String mainCategory,
        String subcategory,
        String note,
        String description) {}
