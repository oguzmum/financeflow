/**
 * Planning module (ADR-0005, ADR-0009 §1): plans that aren't bookings yet. Here: the wishlist (WP-48, FR-WL-*).
 *
 * <p>Hexagonal inside: {@code domain} (no framework, no SQL), application services in this package (the public API),
 * persistence and web adapters. Reads category details only through the ledger's public API. {@code reporting} reads
 * the planned wishlist expense through {@link financeflow.planning.WishlistService#plannedExpense()} (read only). The
 * jOOQ classes of the planning tables are generated into {@code ledger :: schema} with the rest of the schema.
 */
@ApplicationModule(
        displayName = "Planning",
        allowedDependencies = {"shared", "ledger", "ledger :: domain", "ledger :: schema"})
package financeflow.planning;

import org.springframework.modulith.ApplicationModule;
