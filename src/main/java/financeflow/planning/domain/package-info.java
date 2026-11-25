/**
 * Standing-order domain model (ADR-0009): framework-free, checked by {@code ArchitectureRulesTest}. Due-date
 * arithmetic, amount versions, the monthly overview calculation and the port the persistence adapter implements.
 *
 * <p>Named interface: {@code StandingOrderRuleViolation} is mapped to Problem Details by the app's exception handler.
 */
@NamedInterface("domain")
package financeflow.planning.domain;

import org.springframework.modulith.NamedInterface;
