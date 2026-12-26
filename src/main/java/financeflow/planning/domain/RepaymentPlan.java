package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.LongStream;

/**
 * How I want to pay off a financing (ADR-0015 §3). At most one per financing.
 *
 * @param scenario the chosen one
 */
public record RepaymentPlan(long financingId, Scenario scenario, Choice choice) {

    public RepaymentPlan {
        Objects.requireNonNull(choice);
        require(scenario != null, "Das Szenario fehlt.");
    }

    public enum Scenario {
        /** Invest and take a new loan for the balloon payment. */
        FINANCE,
        /** Save for the balloon payment. */
        SAVE,
        /** Keep paying (no balloon payment). */
        CONTINUE,
        /** One extra payment. */
        ONCE,
        /** The one-off extra payment plus one every year. */
        YEARLY;

        public boolean hasExtraPayments() {
            return this == ONCE || this == YEARLY;
        }
    }

    /**
     * The figures the scenarios are computed with.
     *
     * @param sourceAccountId where the extra payments come from; required with an amount
     * @param onceAmount 0 = none
     * @param onceDate day of the one-off, and the day of the yearly ones; required with an amount
     * @param yearlyAmount 0 = none
     * @param savingsMonthly overrides what {@link Scenario#SAVE} puts into savings; {@code null} = computed
     */
    public record Choice(
            Long sourceAccountId, Money onceAmount, LocalDate onceDate, Money yearlyAmount, Money savingsMonthly) {

        public Choice {
            require(onceAmount != null && !onceAmount.isNegative(), "Die Sondertilgung darf nicht negativ sein.");
            require(yearlyAmount != null && !yearlyAmount.isNegative(), "Die Extra-Tilgung darf nicht negativ sein.");
            boolean any = onceAmount.isPositive() || yearlyAmount.isPositive();
            require(!any || onceDate != null, "Das Datum der Sondertilgung fehlt.");
            require(!any || sourceAccountId != null, "Das Konto für die Sondertilgung fehlt.");
            require(savingsMonthly == null || !savingsMonthly.isNegative(), "Die Sparrate darf nicht negativ sein.");
        }

        /** The extra payments of a scenario after {@code today} and before {@code end}, oldest first. */
        public List<FinancingExtraPayment> extraPayments(Scenario scenario, LocalDate today, LocalDate end) {
            if (!scenario.hasExtraPayments() || onceDate == null) {
                return List.of();
            }
            // Without a one-off amount the yearly ones start on its date
            long years = scenario == Scenario.YEARLY && yearlyAmount.isPositive() && end.isAfter(onceDate)
                    ? onceDate.until(end).getYears()
                    : 0;
            return LongStream.rangeClosed(0, years)
                    .mapToObj(n -> new Dated(
                            onceDate.plusYears(n), n == 0 && onceAmount.isPositive() ? onceAmount : yearly(scenario)))
                    .filter(d -> d.amount().isPositive()
                            && d.date().isAfter(today)
                            && d.date().isBefore(end))
                    .map(d -> new FinancingExtraPayment(d.date(), d.amount(), true))
                    .toList();
        }

        private Money yearly(Scenario scenario) {
            return scenario == Scenario.YEARLY ? yearlyAmount : Money.ZERO;
        }

        private record Dated(LocalDate date, Money amount) {}
    }
}
