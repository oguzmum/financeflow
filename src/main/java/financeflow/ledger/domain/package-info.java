/**
 * Ledger domain model (ADR-0005 §4): framework-free. Must not depend on Spring, jOOQ or the generated schema; checked
 * by {@code ArchitectureRulesTest}. Holds the booking rules and the port ({@link financeflow.ledger.domain.BookingRepository}) the
 * persistence adapter implements.
 */
package financeflow.ledger.domain;
