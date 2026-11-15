package financeflow.migration.domain;

/** A source line the migration file explicitly ignores; recorded with its reason in {@code import_source_row}. */
public record IgnoredLine(int lineNo, String raw, String reason) {}
