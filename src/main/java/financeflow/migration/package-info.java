/**
 * Migration module (ADR-0005, ADR-0013): the Money Manager import, called "Import" in the UI. The full history once,
 * then one month at a time. Creates and deletes ledger data only through ledger's public API. Nothing may depend on
 * this module.
 */
@ApplicationModule(
        displayName = "Migration",
        allowedDependencies = {"shared", "ledger", "ledger :: domain", "ledger :: schema"})
package financeflow.migration;

import org.springframework.modulith.ApplicationModule;
