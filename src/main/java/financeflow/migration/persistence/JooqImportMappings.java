package financeflow.migration.persistence;

import static financeflow.ledger.schema.Tables.IMPORT_ACCOUNT_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_CATEGORY_MAPPING;
import static financeflow.ledger.schema.Tables.IMPORT_IGNORE_RULE;

import financeflow.migration.domain.IgnoreRule;
import financeflow.migration.domain.ImportMappings;
import financeflow.migration.domain.SourceKey;
import financeflow.migration.domain.SourceType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** The stored mappings (ADR-0013 §6). A combination without subcategory is stored with {@code ''}. */
@Repository
class JooqImportMappings implements ImportMappings {

    private final DSLContext dsl;

    JooqImportMappings(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Map<String, Long> accounts() {
        Map<String, Long> result = new LinkedHashMap<>();
        dsl.selectFrom(IMPORT_ACCOUNT_MAPPING)
                .orderBy(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME)
                .forEach(r -> result.put(r.getSourceName(), r.getAccountId()));
        return result;
    }

    @Override
    public Map<SourceKey, Long> categories() {
        Map<SourceKey, Long> result = new LinkedHashMap<>();
        dsl.selectFrom(IMPORT_CATEGORY_MAPPING)
                .forEach(r -> result.put(
                        new SourceKey(
                                SourceType.fromLabel(r.getSourceType()).orElseThrow(),
                                r.getSourceCategory(),
                                r.getSourceSubcategory().isEmpty() ? null : r.getSourceSubcategory()),
                        r.getCategoryId()));
        return result;
    }

    @Override
    public List<IgnoreRule> ignoreRules() {
        return dsl.selectFrom(IMPORT_IGNORE_RULE).fetch(r -> new IgnoreRule(r.getRawLine(), r.getReason()));
    }

    @Override
    public void saveAccount(String sourceName, long accountId) {
        dsl.insertInto(IMPORT_ACCOUNT_MAPPING)
                .set(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME, sourceName)
                .set(IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID, accountId)
                .onConflict(IMPORT_ACCOUNT_MAPPING.SOURCE_NAME)
                .doUpdate()
                .set(IMPORT_ACCOUNT_MAPPING.ACCOUNT_ID, accountId)
                .execute();
    }

    @Override
    public void saveCategory(SourceKey source, long categoryId) {
        String sub = source.subcategory() == null ? "" : source.subcategory();
        dsl.insertInto(IMPORT_CATEGORY_MAPPING)
                .set(IMPORT_CATEGORY_MAPPING.SOURCE_TYPE, source.type().label())
                .set(IMPORT_CATEGORY_MAPPING.SOURCE_CATEGORY, source.category())
                .set(IMPORT_CATEGORY_MAPPING.SOURCE_SUBCATEGORY, sub)
                .set(IMPORT_CATEGORY_MAPPING.CATEGORY_ID, categoryId)
                .onConflict(
                        IMPORT_CATEGORY_MAPPING.SOURCE_TYPE,
                        IMPORT_CATEGORY_MAPPING.SOURCE_CATEGORY,
                        IMPORT_CATEGORY_MAPPING.SOURCE_SUBCATEGORY)
                .doUpdate()
                .set(IMPORT_CATEGORY_MAPPING.CATEGORY_ID, categoryId)
                .execute();
    }

    @Override
    public void saveIgnoreRule(IgnoreRule rule) {
        dsl.insertInto(IMPORT_IGNORE_RULE)
                .set(IMPORT_IGNORE_RULE.RAW_LINE, rule.raw())
                .set(IMPORT_IGNORE_RULE.REASON, rule.reason())
                .onConflictDoNothing()
                .execute();
    }
}
