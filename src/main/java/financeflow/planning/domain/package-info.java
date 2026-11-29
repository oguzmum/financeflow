/**
 * Planning domain model (ADR-0009): framework-free (no Spring, no jOOQ), checked by {@code ArchitectureRulesTest}.
 * Standing orders: due-date arithmetic, amount versions, the monthly overview calculation. Wishlist (WP-48): counted
 * price, planned expense, age and highlight, status transitions. Savings plan (WP-46): ETF list rules, ISIN,
 * allocation, compound interest, savings rate default. Car costs (WP-47): candidates, the acquisition sum type, the
 * full-cost calculation reusing the financing schedule, custom fields. Plus the ports the persistence adapters implement.
 *
 * <p>Named interface: its types are the vocabulary of the planning API, so other modules may use them: the rule
 * violations are mapped to Problem Details by the app's exception handler, {@code reporting} uses
 * {@code PlannedWishlist}.
 */
@NamedInterface("domain")
package financeflow.planning.domain;

import org.springframework.modulith.NamedInterface;
