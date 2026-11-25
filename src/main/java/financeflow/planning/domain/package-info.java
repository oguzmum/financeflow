/**
 * Planning domain: framework-free (no Spring, no jOOQ); checked by {@code ArchitectureRulesTest}. Wishlist rules
 * (WP-48): counted price, planned expense, age and highlight, status transitions.
 *
 * <p>Named interface: its types are the vocabulary of the planning API (e.g. {@code PlannedWishlist}), so other modules
 * ({@code reporting}) may use them.
 */
@NamedInterface("domain")
package financeflow.planning.domain;

import org.springframework.modulith.NamedInterface;
