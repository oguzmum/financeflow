/**
 * Planning module (ADR-0005, ADR-0009): plans that aren't bookings (yet). Standing orders and recurring
 * income/expenses with the monthly overview (WP-39), the balance projection (WP-41, FR-PRJ-1), the wishlist
 * (WP-48, FR-WL-*), the savings plan (WP-46, FR-ETF-*) and the car cost calculator (WP-47, FR-CAR-*).
 *
 * <p>Hexagonal inside, like the ledger: {@code domain} (no framework, no SQL), application services in this package
 * (the public API), the jOOQ adapter in {@code persistence}, the REST adapter in {@code web}. Writes bookings only
 * through the ledger's public API ({@code BookingService}) and reads category details, accounts and balances only
 * through it too. Its tables
 * ({@code standing_order*}, {@code wish_item}, {@code wishlist_settings},
 * {@code savings_plan_etf}, {@code car_*}) are generated into the ledger's schema
 * package like every table, but only this module touches them. The ledger knows nothing about planning.
 * {@code reporting} reads the planned wishlist expense through
 * {@link financeflow.planning.WishlistService#plannedExpense()} (read only). Planning implements the ledger's outbound
 * port {@code CategoryReferences}, so a category merge re-points standing orders, financings and the planned wishlist
 * category (WP-45). The projection's start value and the savings plan's start capital and actual shares use the
 * depots' market values from {@code portfolio} (WP-49, ADR-0011 §3); {@code portfolio} only reads the ETF table, it
 * doesn't depend on this module.
 */
@ApplicationModule(
        displayName = "Planning",
        allowedDependencies = {
            "shared",
            "ledger",
            "ledger :: domain",
            "ledger :: schema",
            "portfolio",
            "portfolio :: domain"
        })
package financeflow.planning;

import org.springframework.modulith.ApplicationModule;
