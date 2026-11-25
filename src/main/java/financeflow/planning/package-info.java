/**
 * Planning module (ADR-0005, ADR-0009): plans that aren't bookings (yet). Standing orders and recurring
 * income/expenses with the monthly overview (WP-39) and the balance projection (WP-41, FR-PRJ-1), and the wishlist
 * (WP-48, FR-WL-*).
 *
 * <p>Hexagonal inside, like the ledger: {@code domain} (no framework, no SQL), application services in this package
 * (the public API), the jOOQ adapter in {@code persistence}, the REST adapter in {@code web}. Writes bookings only
 * through the ledger's public API ({@code BookingService}) and reads category details only through it too. Its tables
 * ({@code standing_order*}, {@code wish_item}, {@code wishlist_settings}) are generated into the ledger's schema
 * package like every table, but only this module touches them. The ledger knows nothing about planning.
 * {@code reporting} reads the planned wishlist expense through
 * {@link financeflow.planning.WishlistService#plannedExpense()} (read only).
 */
@ApplicationModule(
        displayName = "Planning",
        allowedDependencies = {"shared", "ledger", "ledger :: domain", "ledger :: schema"})
package financeflow.planning;

import org.springframework.modulith.ApplicationModule;
