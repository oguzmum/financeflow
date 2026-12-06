package financeflow.migration;

import financeflow.ledger.domain.AccountKind;
import financeflow.ledger.domain.AccountScope;
import financeflow.migration.domain.SourceKey;

/** Mappings chosen in the wizard for a later import (ADR-0013 §6). Part of the batch until the commit writes them. */
public sealed interface MappingChoice {

    /** A Money Manager account name onto an existing account. */
    record ToAccount(String sourceName, long accountId) implements MappingChoice {}

    /** A Money Manager account name onto an account the import creates. Same name twice = one new account. */
    record NewAccount(String sourceName, String name, AccountKind kind, AccountScope scope, Long parentId)
            implements MappingChoice {}

    /** An income or expense combination onto an existing, active category of the matching kind. */
    record ToCategory(SourceKey source, long categoryId) implements MappingChoice {}
}
