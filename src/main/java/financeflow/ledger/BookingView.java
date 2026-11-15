package financeflow.ledger;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * A booking as shown in lists: with account and category names.
 *
 * @param mainCategory the main category's name for income and expenses, else {@code null}
 * @param subcategory {@code null} if booked on the main category itself
 */
public record BookingView(
        long id,
        BookingKind kind,
        LocalDate date,
        Money amount,
        long accountId,
        String accountName,
        Long toAccountId,
        String toAccountName,
        Long categoryId,
        String mainCategory,
        String subcategory,
        CorrectionDirection direction,
        String note,
        String description) {}
