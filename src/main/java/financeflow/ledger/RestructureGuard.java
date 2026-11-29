package financeflow.ledger;

import financeflow.shared.Money;

/**
 * The preview's counts as the client saw them, sent back with the real merge or move (optimistic guard, WP-45). If
 * the data changed in between, the call fails with {@code CATEGORY_CHANGED} (409) instead of doing something the user
 * didn't confirm.
 */
public record RestructureGuard(int bookingCount, Money bookingSum, int standingOrders, int financings) {}
