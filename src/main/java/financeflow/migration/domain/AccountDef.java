package financeflow.migration.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * A target account from the migration file (ADR-0008 §1).
 *
 * @param parent name of the parent account, or {@code null} for a top-level account
 * @param closedOn closing date for a historical account, or {@code null}
 * @param sourceNames Money Manager account names that map onto this account
 */
public record AccountDef(
        String name, AccountKind kind, Scope scope, String parent, LocalDate closedOn, List<String> sourceNames) {

    public AccountDef {
        sourceNames = List.copyOf(sourceNames);
    }
}
