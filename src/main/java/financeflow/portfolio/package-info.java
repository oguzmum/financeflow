/**
 * Portfolio module (ADR-0011, WP-49, FR-ACC-4): positions of the brokerage accounts, valuations entered by hand on
 * reporting dates (Stichtage) and the market value derived from them. The market value is an estimate kept apart from
 * the exact bookings: never a booking, never stored, combined with the booked flows at read time.
 *
 * <p>Hexagonal inside like {@code planning}: {@code domain} (no framework, no SQL), the application service in this
 * package (the public API), the jOOQ adapter in {@code persistence}, the REST adapter in {@code web}. Reads accounts and
 * booked balances only through the ledger's public API. Its tables ({@code holding_position}, {@code holding_valuation},
 * {@code holding_valuation_line}) are generated into the ledger's schema package like every table, but only this
 * module writes them.
 *
 * <p>The optional link of a position to a savings plan ETF (WP-46) is a foreign key with {@code ON DELETE SET NULL};
 * this module reads {@code savings_plan_etf} read-only (names and ISINs as defaults) instead of depending on
 * {@code planning}: {@code planning} itself asks this module for market values and actual shares, and module
 * dependencies must not form a cycle. {@code reporting} and {@code planning} use the batch API
 * {@link financeflow.portfolio.PortfolioService#marketValues} once per request.
 */
@ApplicationModule(
        displayName = "Portfolio",
        allowedDependencies = {"shared", "ledger", "ledger :: domain", "ledger :: schema"})
package financeflow.portfolio;

import org.springframework.modulith.ApplicationModule;
