package financeflow.ledger.domain;

/** What the booking rules need to know about a category. */
public record CategoryRef(long id, String name, CategoryKind kind, boolean archived) {}
