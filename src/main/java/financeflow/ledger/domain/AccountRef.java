package financeflow.ledger.domain;

import java.time.LocalDate;

/** What the booking rules need to know about an account. {@code closedOn} is {@code null} for open accounts. */
public record AccountRef(long id, String name, LocalDate closedOn) {

    public boolean isClosed() {
        return closedOn != null;
    }
}
