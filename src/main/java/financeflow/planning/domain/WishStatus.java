package financeflow.planning.domain;

/** A wish is open until it is bought or dropped; both keep it as history (FR-WL-3). */
public enum WishStatus {
    OPEN,
    BOUGHT,
    DROPPED
}
