package financeflow.migration.domain;

/**
 * A data line that parsed cleanly.
 *
 * @param lineNo physical line in the file (the header is line 1), stored as {@code import_source_row.line_no}
 * @param raw the line exactly as exported, without the line ending
 */
public record SourceRow(int lineNo, String raw, SourceRecord record) {}
