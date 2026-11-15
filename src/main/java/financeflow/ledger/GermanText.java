package financeflow.ledger;

import financeflow.ledger.domain.BookingKind;
import financeflow.ledger.domain.CategoryKind;
import financeflow.shared.Money;
import financeflow.shared.MoneyFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/** Values inside the German rule messages ({@link financeflow.ledger.domain.LedgerRuleViolation}). */
final class GermanText {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private GermanText() {}

    /** {@code 2025-03-01} → {@code 01.03.2025} */
    static String date(LocalDate date) {
        return DATE.format(date);
    }

    /** {@code 123456} cents → {@code 1.234,56 €} */
    static String money(Money money) {
        return MoneyFormat.format(money);
    }

    /** As in „eine Ausgabe“. */
    static String booking(BookingKind kind) {
        return switch (kind) {
            case INCOME -> "Einnahme";
            case EXPENSE -> "Ausgabe";
            case TRANSFER -> "Umbuchung";
            case CORRECTION -> "Korrektur";
        };
    }

    /** As in „eine Ausgabenkategorie“. */
    static String category(CategoryKind kind) {
        return switch (kind) {
            case INCOME -> "Einnahmenkategorie";
            case EXPENSE -> "Ausgabenkategorie";
        };
    }
}
