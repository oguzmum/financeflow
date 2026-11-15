package financeflow.reporting;

/** Cost type of an expense main category (ADR-0004); income has none. */
public enum CostType {
    FIXED,
    VARIABLE;

    static CostType ofDb(String value) {
        return value == null ? null : valueOf(value.toUpperCase());
    }

    String dbValue() {
        return name().toLowerCase();
    }
}
