package financeflow.migration.domain;

/**
 * One reason the import can't be confirmed (ADR-0008 §4). The preview lists all of them; Confirm is only possible
 * without any.
 *
 * @param lineNo the CSV line it is about, or {@code null} if it isn't about one line (file, mapping, ledger)
 */
public record ImportProblem(Type type, Integer lineNo, String message) {

    public enum Type {
        FILE,
        PERIOD,
        GAP,
        INVALID_LINE,
        OUT_OF_PERIOD,
        UNMAPPED_ACCOUNT,
        UNMAPPED_CATEGORY,
        UNPAIRED_TRANSFER,
        TRANSFER_TO_SELF,
        STALE_IGNORE,
        LEDGER_NOT_EMPTY,
        CLOSED_ACCOUNT,
        LEDGER_RULE,
        DATABASE
    }

    public static ImportProblem general(Type type, String message) {
        return new ImportProblem(type, null, message);
    }

    @Override
    public String toString() {
        return (lineNo == null ? "" : "line " + lineNo + ": ") + message;
    }
}
