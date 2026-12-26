package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The content of a new financing (ADR-0010 §1, WP-42 create form). The constructor checks every rule that needs no
 * other rows; the ledger rules (account open, expense category active) are checked by the service.
 *
 * @param installment 0 = one-off payment: no interest, {@code firstDueDate} = {@code lastDueDate} = the day it is due
 * @param lastDueDate optional: the last regular payment (Schlussrate am)
 * @param fixedRateEnd optional: end of the fixed-rate period (Ende Zinsbindung); needs {@code followUpRate}
 * @param followUpRate the assumed follow-up rate after {@code fixedRateEnd} (creates an {@code assumed} terms version)
 * @param remainingToday optional: remaining debt today according to the bank (a balance check at today)
 */
public record NewFinancing(
        String name,
        long accountId,
        long categoryId,
        Money principal,
        BigDecimal interestRate,
        Money installment,
        LocalDate firstDueDate,
        LocalDate lastDueDate,
        LocalDate fixedRateEnd,
        BigDecimal followUpRate,
        Money remainingToday,
        String note) {

    public NewFinancing {
        name = Financing.checkName(name);
        note = Financing.checkNote(note);
        require(principal != null && principal.isPositive(), "Der Darlehensbetrag muss größer als 0 sein.");
        require(firstDueDate != null, "Die erste Rate fehlt.");
        // the terms record checks rate and installment
        new FinancingTerms(firstDueDate, interestRate, installment, false);
        if (installment.isZero()) {
            require(
                    firstDueDate.equals(lastDueDate),
                    "Ohne monatliche Rate gibt es nur eine Einmalzahlung: erste Rate und Schlussrate müssen am selben"
                            + " Tag sein.");
            require(interestRate.signum() == 0, "Eine Einmalzahlung hat keinen Sollzins.");
        }
        if (lastDueDate != null) {
            require(
                    !lastDueDate.isBefore(firstDueDate),
                    "Die Schlussrate liegt vor der ersten Rate (" + Financing.germanDate(firstDueDate) + ").");
        }
        require(
                (fixedRateEnd == null) == (followUpRate == null),
                "Für das Ende der Zinsbindung braucht es einen angenommenen Anschlusszins, und umgekehrt.");
        if (fixedRateEnd != null) {
            require(
                    !fixedRateEnd.isBefore(firstDueDate),
                    "Die Zinsbindung endet vor der ersten Rate (" + Financing.germanDate(firstDueDate) + ").");
            require(
                    lastDueDate == null || fixedRateEnd.isBefore(lastDueDate),
                    "Die Zinsbindung endet erst mit oder nach der Schlussrate.");
            new FinancingTerms(fixedRateEnd, followUpRate, installment, true);
        }
        require(remainingToday == null || !remainingToday.isNegative(), "Die Restschuld darf nicht negativ sein.");
    }

    /**
     * The financing as it will be stored.
     *
     * @param bookFrom today (ADR-0009 §4): payments before it are never booked
     */
    public Financing toFinancing(long id, LocalDate bookFrom) {
        List<FinancingTerms> terms = new ArrayList<>();
        terms.add(new FinancingTerms(firstDueDate, interestRate, installment, false));
        Financing probe = new Financing(
                id,
                name,
                accountId,
                categoryId,
                principal,
                firstDueDate,
                lastDueDate,
                bookFrom,
                note,
                null,
                terms,
                List.of(),
                List.of());
        if (probe.isOneOff()) {
            require(!firstDueDate.isBefore(bookFrom), "Das Datum der Einmalzahlung liegt in der Vergangenheit.");
        }
        if (lastDueDate != null) {
            require(
                    probe.isDueDate(lastDueDate),
                    "Die Schlussrate muss auf einen Ratentermin fallen (monatlich ab "
                            + Financing.germanDate(firstDueDate) + ").");
        }
        if (fixedRateEnd != null) {
            terms.add(new FinancingTerms(firstDueAfter(fixedRateEnd), followUpRate, installment, true));
        }
        return new Financing(
                id,
                name,
                accountId,
                categoryId,
                principal,
                firstDueDate,
                lastDueDate,
                bookFrom,
                note,
                null,
                terms,
                List.of(),
                remainingToday == null ? List.of() : List.of(new BalanceCheck(bookFrom, remainingToday)));
    }

    /** The first due date after {@code date}: the follow-up rate applies from there. */
    private LocalDate firstDueAfter(LocalDate date) {
        for (long n = 0; ; n++) {
            LocalDate due = firstDueDate.plusMonths(n);
            if (due.isAfter(date)) {
                return due;
            }
        }
    }
}
