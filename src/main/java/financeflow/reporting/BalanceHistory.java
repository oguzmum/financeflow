package financeflow.reporting;

import financeflow.shared.Money;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * Month-end balances of one account or a sum of accounts (WP-43, FR-OV-4), computed from the bookings.
 *
 * @param account set for a single account
 * @param group set for a sum
 * @param scope the sum's scope, or the account's own
 * @param accounts the included accounts, closed ones too
 * @param openingDate the last day of the month before the first row; {@code null} without rows
 * @param openingBalance the balance at {@code openingDate}; {@code null} without rows
 * @param openingLiquid {@link BalanceGroup#TOTAL} with rows only: the Liquide part of the opening balance
 * @param openingBrokerage {@link BalanceGroup#TOTAL} with rows only: the Depots part of the opening balance
 * @param months oldest first; empty if the selection has no bookings up to today
 * @param hasCorrections a month in {@code months} has at least one correction booking
 */
public record BalanceHistory(
        Account account,
        BalanceGroup group,
        Scope scope,
        TrendRange range,
        LocalDate today,
        List<Account> accounts,
        LocalDate openingDate,
        Money openingBalance,
        Money openingLiquid,
        Money openingBrokerage,
        List<Month> months,
        boolean hasCorrections) {

    /**
     * @param kind as stored: {@code checking}, {@code savings}, {@code cash}, {@code brokerage}
     * @param closedOn {@code null} for an open account
     */
    public record Account(long id, String name, String kind, Scope scope, Long parentId, LocalDate closedOn) {

        public boolean brokerage() {
            return BalanceGroup.BROKERAGE_KIND.equals(kind);
        }
    }

    /**
     * One calendar month. {@code inflows − |outflows| + corrections = change}; for a sum, transfers between included
     * accounts are in neither inflows nor outflows.
     *
     * @param to the last day that counts: the month end, today in the current month
     * @param inflows income and transfers in (≥ 0)
     * @param outflows expenses and transfers out (≤ 0)
     * @param corrections balance corrections, net (signed)
     * @param change against the previous month end
     * @param current the running month (balance as of today)
     * @param liquid {@link BalanceGroup#TOTAL} only: month-end balance of the Liquide accounts
     * @param brokerage {@link BalanceGroup#TOTAL} only: month-end balance of the Depots
     */
    public record Month(
            YearMonth month,
            LocalDate to,
            Money inflows,
            Money outflows,
            Money corrections,
            Money endBalance,
            Money change,
            boolean current,
            Money liquid,
            Money brokerage) {}
}
