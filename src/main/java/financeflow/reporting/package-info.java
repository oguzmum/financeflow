/**
 * Reporting module (ADR-0005): read-only SQL on ledger's schema, straight into view models. Reads the planned
 * wishlist expense through {@code planning}'s public API (WP-48, read only) and the depots' market values through
 * {@code portfolio}'s batch API (WP-49, ADR-0011 §3, one call per request).
 */
@ApplicationModule(
        displayName = "Reporting",
        allowedDependencies = {
            "shared",
            "ledger :: schema",
            "planning",
            "planning :: domain",
            "portfolio",
            "portfolio :: domain"
        })
package financeflow.reporting;

import org.springframework.modulith.ApplicationModule;
