package financeflow.migration.domain;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CorrectionDirection;
import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;

/**
 * A booking the migration will create, still referring to accounts and categories by name (their ids only exist once
 * the dry run or commit has created them).
 *
 * @param toAccount target account for transfers, otherwise {@code null}
 * @param category target category for income and expenses, otherwise {@code null}
 * @param direction for corrections, otherwise {@code null}
 * @param sources the CSV lines it comes from: one, or two for a transfer (lineage, QA-2)
 */
public record PlannedBooking(
        BookingKind kind,
        LocalDate date,
        Money amount,
        String account,
        String toAccount,
        CategoryPath category,
        CorrectionDirection direction,
        String note,
        String description,
        List<SourceRow> sources) {

    public PlannedBooking {
        sources = List.copyOf(sources);
    }
}
