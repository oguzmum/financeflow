package financeflow.migration.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * The six row types of the Money Manager export (CSV spec §3), in the source's own vocabulary. Turning them into
 * FinanceFlow booking kinds (including the {@code Modified Bal.} corrections) is the classify step (ADR-0008 §2.4).
 */
public enum SourceType {
    EXPENSE("Exp."),
    INCOME("Income"),
    TRANSFER_OUT("Transfer-Out"),
    TRANSFER_IN("Transfer-In"),
    INCOME_BALANCE("Income Balance"),
    EXPENSE_BALANCE("Expense Balance");

    private final String label;

    SourceType(String label) {
        this.label = label;
    }

    /** The exact text in the {@code Income/Expense} column. */
    public String label() {
        return label;
    }

    public static Optional<SourceType> fromLabel(String label) {
        return Arrays.stream(values()).filter(type -> type.label.equals(label)).findFirst();
    }
}
