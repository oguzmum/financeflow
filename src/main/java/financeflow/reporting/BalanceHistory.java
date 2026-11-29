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
 * @param hasMarketValue an included brokerage account has a valuation (WP-49): the months carry a market value
 * @param openingMarketValue with {@code hasMarketValue} and rows: {@code openingBalance} with market values
 * @param openingBrokerageMarketValue {@link BalanceGroup#TOTAL} with market values: the Depots part of it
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
        boolean hasCorrections,
        boolean hasMarketValue,
        Money openingMarketValue,
        Money openingBrokerageMarketValue) {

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
     * @param marketValue with market values only (WP-49): {@code endBalance} with the depots at their market value
     * @param brokerageMarketValue {@link BalanceGroup#TOTAL} with market values only: market value of the Depots
     * @param valuationDate with market values only: the oldest valuation date a depot's value at {@code to} is
     *     based on; {@code null} while no included depot has a valuation up to {@code to}
     * @param carriedForward with market values only: a depot's value at {@code to} is carried forward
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
            Money brokerage,
            Money marketValue,
            Money brokerageMarketValue,
            LocalDate valuationDate,
            boolean carriedForward) {}
}
