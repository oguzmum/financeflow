/**
 * Portfolio domain model (ADR-0011): framework-free (no Spring, no jOOQ), checked by {@code ArchitectureRulesTest}.
 * Positions and their list rules, valuations and their rules, the market value at a date (valuation + booked flows
 * since), gain, shares of the positions and changes since the previous valuation. Plus the port the persistence
 * adapter implements.
 *
 * <p>Named interface: its types are the vocabulary of the portfolio API, used by {@code reporting} and
 * {@code planning} ({@code MarketValue}, {@code MarketValues}) and by the app's exception handler
 * ({@code PortfolioViolation}).
 */
@NamedInterface("domain")
package financeflow.portfolio.domain;

import org.springframework.modulith.NamedInterface;
