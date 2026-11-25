/**
 * Reporting module (ADR-0005): read-only SQL on ledger's schema, straight into view models. Reads the planned
 * wishlist expense through {@code planning}'s public API (WP-48, read only).
 */
@ApplicationModule(
        displayName = "Reporting",
        allowedDependencies = {"shared", "ledger :: schema", "planning", "planning :: domain"})
package financeflow.reporting;

import org.springframework.modulith.ApplicationModule;
