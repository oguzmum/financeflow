package financeflow.migration.domain;

/**
 * An explained rejection: the source line with exactly this raw text is not migrated (ADR-0008 §1). Matched by raw
 * line, not line number, because line numbers shift between exports.
 */
public record IgnoreRule(String raw, String reason) {}
