package financeflow.migration.domain;

/**
 * The mapping key of a Money Manager category: (type, category, subcategory), never a name alone (CSV spec §4.2).
 *
 * @param subcategory {@code null} for rows without a subcategory
 */
public record SourceKey(SourceType type, String category, String subcategory) {

    public static SourceKey of(SourceRecord record) {
        return new SourceKey(record.type(), record.category(), record.subcategory());
    }
}
