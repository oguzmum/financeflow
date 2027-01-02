package financeflow.planning.domain;

import static financeflow.planning.domain.FinancingRuleViolation.require;

import financeflow.shared.Money;
import java.time.YearMonth;

/**
 * The general assumptions behind every repayment scenario (ADR-0015): what I put aside per month and where it goes, my
 * living costs, returns, taxes and the terms of a new loan. Stored once, not per plan.
 *
 * @param mainAccountId pays the transfers and the living costs
 * @param monthlyAmount put aside per month; replaces the monthly transfers into the reserve and savings accounts;
 *     {@code null} = automatic: what the month leaves on the main account, annual costs included (WP-58)
 * @param buffer what an automatic amount leaves on the main account every month
 * @param firstAccountId gets the monthly amount in {@code firstMonth} instead; both or neither
 * @param reserveTarget the reserve is filled up to this first and never used
 * @param savingsShare part of the monthly amount that goes to savings when nothing has to be saved for
 * @param livingCosts per month, everything no standing order covers
 * @param spendingAccountId monthly transfers there count as spent, e.g. pocket money; {@code null} for none
 * @param feePermille the bank's fee for an extra payment, ‰ of it
 * @param loanPermille interest p.a. of a new loan for what is missing at the end
 */
public record RepaymentSettings(
        long mainAccountId,
        Money monthlyAmount,
        Money buffer,
        Long firstAccountId,
        YearMonth firstMonth,
        long reserveAccountId,
        Money reserveTarget,
        long savingsAccountId,
        long depotAccountId,
        Money savingsShare,
        Money livingCosts,
        Long spendingAccountId,
        int returnPermille,
        int gainsTaxPermille,
        int savingsPermille,
        int feePermille,
        int loanPermille,
        int loanMonths) {

    public RepaymentSettings {
        require(monthlyAmount == null || notNegative(monthlyAmount), "Der monatliche Betrag darf nicht negativ sein.");
        require(notNegative(buffer), "Der Puffer darf nicht negativ sein.");
        require(
                (firstAccountId == null) == (firstMonth == null),
                "Für den ersten Monat fehlt das Konto oder der Monat.");
        require(notNegative(reserveTarget), "Das Ziel des Notgroschens darf nicht negativ sein.");
        require(
                notNegative(savingsShare) && (monthlyAmount == null || savingsShare.compareTo(monthlyAmount) <= 0),
                "Der Anteil fürs Tagesgeld muss zwischen 0 und dem monatlichen Betrag liegen.");
        require(notNegative(livingCosts), "Die Pauschale darf nicht negativ sein.");
        require(returnPermille >= -200 && returnPermille <= 200, "Die Rendite muss zwischen −20 und 20 % liegen.");
        require(gainsTaxPermille >= 0 && gainsTaxPermille <= 500, "Die Steuer muss zwischen 0 und 50 % liegen.");
        require(savingsPermille >= 0 && savingsPermille <= 200, "Der Tagesgeldzins muss zwischen 0 und 20 % liegen.");
        require(feePermille >= 0 && feePermille <= 100, "Die Gebühr muss zwischen 0 und 10 % liegen.");
        require(loanPermille >= 0 && loanPermille <= 300, "Der Kreditzins muss zwischen 0 und 30 % liegen.");
        require(loanMonths >= 1 && loanMonths <= 360, "Der neue Kredit muss 1 bis 360 Monate laufen.");
        require(
                mainAccountId != reserveAccountId
                        && mainAccountId != savingsAccountId
                        && mainAccountId != depotAccountId
                        && (firstAccountId == null || firstAccountId != mainAccountId),
                "Vom Zahlkonto kann nicht auf dasselbe Konto übertragen werden.");
        require(
                depotAccountId != savingsAccountId && depotAccountId != reserveAccountId,
                "Depot und Sparkonto müssen verschieden sein.");
        require(
                spendingAccountId == null
                        || (spendingAccountId != mainAccountId
                                && spendingAccountId != reserveAccountId
                                && spendingAccountId != savingsAccountId
                                && spendingAccountId != depotAccountId
                                && !spendingAccountId.equals(firstAccountId)),
                "Das Konto zum Ausgeben darf kein Konto sein, auf dem du zahlst oder sparst.");
    }

    public boolean isAutomatic() {
        return monthlyAmount == null;
    }

    private static boolean notNegative(Money value) {
        return value != null && !value.isNegative();
    }
}
