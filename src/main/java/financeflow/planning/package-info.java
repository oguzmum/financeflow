/**
 * Planning module (ADR-0005, ADR-0009): standing orders and recurring income/expenses, the monthly overview and later
 * the projection (FR-PRJ-1).
 *
 * <p>Hexagonal inside, like the ledger: {@code domain} (no framework, no SQL), application services in this package,
 * the jOOQ adapter in {@code persistence}, the REST adapter in {@code web}. Writes bookings only through the ledger's
 * public API ({@code BookingService}). Its tables ({@code standing_order*}) are generated into the ledger's schema
 * package like every table, but only this module touches them. The ledger knows nothing about planning.
 */
@ApplicationModule(
        displayName = "Planning",
        allowedDependencies = {"shared", "ledger", "ledger :: domain", "ledger :: schema"})
package financeflow.planning;

import org.springframework.modulith.ApplicationModule;
