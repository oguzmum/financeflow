package financeflow.ledger.domain;

import java.time.LocalDate;

/**
 * An account as stored, for the master-data use cases.
 *
 * @param parentId {@code null} for a top-level account
 * @param closedOn {@code null} for an open account
 */
public record AccountDetails(
        long id, String name, AccountKind kind, AccountScope scope, Long parentId, LocalDate closedOn) {

    public boolean isTopLevel() {
        return parentId == null;
    }

    public boolean isClosed() {
        return closedOn != null;
    }
}
