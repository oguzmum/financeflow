/**
 * Ledger domain model (ADR-0005 §4): framework-free. Must not depend on Spring, jOOQ or the generated schema; checked
 * by {@code ArchitectureRulesTest}. Holds the booking rules and the port ({@link financeflow.ledger.domain.BookingRepository}) the
 * persistence adapter implements.
 *
 * <p>Named interface: its types are the vocabulary of the ledger's public API (e.g. {@code Booking}), so other modules
 * ({@code migration}) may use them.
 */
@NamedInterface("domain")
package financeflow.ledger.domain;

import org.springframework.modulith.NamedInterface;
