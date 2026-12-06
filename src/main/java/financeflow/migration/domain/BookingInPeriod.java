package financeflow.migration.domain;

import financeflow.ledger.domain.BookingKind;
import financeflow.shared.Money;
import java.time.LocalDate;

/**
 * A booking a replace deletes (ADR-0013 §4).
 *
 * @param imported whether an earlier import wrote it; the preview lists the others (F7)
 */
public record BookingInPeriod(
        long id,
        LocalDate date,
        BookingKind kind,
        Money amount,
        long accountId,
        Long toAccountId,
        Long categoryId,
        String note,
        boolean imported) {}
