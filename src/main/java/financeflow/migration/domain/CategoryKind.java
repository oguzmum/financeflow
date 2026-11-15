package financeflow.migration.domain;

/**
 * Kind of a target category (ADR-0004). In name paths it is the first segment: {@code Ausgabe/…} or {@code Einnahme/…}.
 */
public enum CategoryKind {
    EXPENSE("Ausgabe"),
    INCOME("Einnahme");

    private final String pathPrefix;

    CategoryKind(String pathPrefix) {
        this.pathPrefix = pathPrefix;
    }

    public String pathPrefix() {
        return pathPrefix;
    }
}
