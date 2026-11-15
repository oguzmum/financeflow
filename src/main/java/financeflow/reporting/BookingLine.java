package financeflow.reporting;

import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * One booking behind a cell (FR-IE-4).
 *
 * @param subcategory {@code null} if booked on the main category itself
 */
public record BookingLine(
        long id,
        LocalDate date,
        Money amount,
        String account,
        String mainCategory,
        String subcategory,
        String note,
        String description) {}
