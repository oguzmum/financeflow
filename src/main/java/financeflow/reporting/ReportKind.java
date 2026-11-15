package financeflow.reporting;

/** Which view (FR-IE-1, FR-IE-2). Transfers and corrections never count as either (FR-IE-5). */
public enum ReportKind {
    INCOME,
    EXPENSE;

    String dbValue() {
        return name().toLowerCase();
    }
}
