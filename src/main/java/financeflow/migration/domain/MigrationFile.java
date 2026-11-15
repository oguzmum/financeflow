package financeflow.migration.domain;

import java.util.List;

/**
 * The private migration file (ADR-0008 §1): target accounts, target category tree, mappings and ignore list. The single
 * source of truth for every run; it lives on my Mac, not in the database, so it survives every reset.
 */
public record MigrationFile(
        List<AccountDef> accounts, List<CategoryDef> categories, List<MappingRule> mappings, List<IgnoreRule> ignore) {

    public static final int VERSION = 1;

    public MigrationFile {
        accounts = List.copyOf(accounts);
        categories = List.copyOf(categories);
        mappings = List.copyOf(mappings);
        ignore = List.copyOf(ignore);
    }
}
