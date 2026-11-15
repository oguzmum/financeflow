package financeflow.migration.domain;

/** Maps one Money Manager category combination onto a target category. */
public record MappingRule(SourceKey source, CategoryPath target) {}
