package financeflow.reporting;

/** Private or business view (FR-ACC-5): decided by the account's scope only (Q14). */
public enum Scope {
    PRIVATE,
    BUSINESS;

    String dbValue() {
        return name().toLowerCase();
    }
}
