package financeflow.migration.domain;

import java.time.LocalDate;

/**
 * A source line the ignore list explicitly skips; recorded with its reason in {@code import_source_row}.
 *
 * @param date the row's date, {@code null} if the line couldn't be parsed
 */
public record IgnoredLine(int lineNo, String raw, String reason, LocalDate date) {}
