package financeflow.migration.domain;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;

/**
 * Resolves Money Manager names onto the target accounts and categories of a valid migration file (FR-IMP-2, ADR-0008
 * step 6). Stateless apart from the file: every run reads the file again, so a mapping added there applies to every
 * later import, and nothing about Money Manager is ever stored in the ledger (ADR-0004 rule 15).
 *
 * <p>Names match exactly (after the trimming and NFC normalization both the CSV reader and the file parser apply).
 */
public final class SourceMapping {

    private final Map<String, AccountDef> accountsBySourceName = new HashMap<>();
    private final Map<SourceKey, CategoryPath> categoriesBySource = new HashMap<>();

    /** @param file a file without {@link MigrationFileValidator} problems */
    public SourceMapping(MigrationFile file) {
        for (AccountDef account : file.accounts()) {
            account.sourceNames().forEach(name -> accountsBySourceName.put(name, account));
        }
        file.mappings().forEach(rule -> categoriesBySource.put(rule.source(), rule.target()));
    }

    public Optional<AccountDef> account(String sourceName) {
        return Optional.ofNullable(accountsBySourceName.get(sourceName));
    }

    public Optional<CategoryPath> category(SourceKey source) {
        return Optional.ofNullable(categoriesBySource.get(source));
    }

    /**
     * Everything in the given rows that the file doesn't map yet: account names (both sides of a transfer) and the
     * category combinations of real income and expense rows. Balance corrections need no category.
     */
    public Unmapped unmapped(Collection<SourceRow> rows) {
        SortedSet<String> accounts = new TreeSet<>();
        SortedSet<SourceKey> categories = new TreeSet<>(SOURCE_KEY_ORDER);
        for (SourceRow row : rows) {
            SourceRecord record = row.record();
            if (account(record.account()).isEmpty()) {
                accounts.add(record.account());
            }
            if (record.isTransfer() && account(record.category()).isEmpty()) {
                accounts.add(record.category()); // the counter-account (CSV spec §3)
            }
            if (record.needsCategoryMapping() && category(SourceKey.of(record)).isEmpty()) {
                categories.add(SourceKey.of(record));
            }
        }
        return new Unmapped(accounts, categories);
    }

    private static final Comparator<SourceKey> SOURCE_KEY_ORDER = Comparator.comparing(SourceKey::type)
            .thenComparing(SourceKey::category)
            .thenComparing(SourceKey::subcategory, Comparator.nullsFirst(Comparator.naturalOrder()));
}
