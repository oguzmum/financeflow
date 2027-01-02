package financeflow.planning.domain;

import financeflow.ledger.domain.AccountDetails;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything the projection page shows (WP-41), computed on request.
 *
 * @param group {@code null} for a single account
 * @param accounts the included open accounts, in the ledger's order
 * @param projection the projection of all included accounts together
 * @param perAccount for a sum: the projection of each included account on its own, by account id; empty otherwise
 * @param liquid for Gesamtvermögen: the Liquide part, else {@code null}
 * @param brokerage for Gesamtvermögen: the Depots part, else {@code null}
 * @param variable variable spending (Ø) of each included account, also when it isn't included in the projection
 * @param variableIncluded whether {@code variable} is part of the projection (the page's switch)
 * @param warnings due dates up to today of orders on the included accounts that aren't booked, oldest first
 * @param standingOrders orders with at least one counted occurrence on the included accounts within the horizon
 * @param futureBookings bookings dated within the horizon that touch the included accounts
 * @param startMarketValueAsOf WP-49: included depots start from their market value; the oldest valuation date it is
 *     based on, {@code null} if no included depot has a valuation
 * @param assumedMonths months with a financing payment on the included accounts under assumed terms (WP-42)
 * @param plan the repayment plan in force that the projection follows (WP-59), {@code null} without one
 * @param planMainAccountId its main account, whose variable spending is the plan's living costs; {@code null} without one
 * @param planFailed there is a plan, but it can't be computed any more, so it isn't included
 */
public record ProjectionReport(
        ProjectionGroup group,
        List<AccountDetails> accounts,
        int months,
        LocalDate end,
        Projection.Result projection,
        Map<Long, Projection.Result> perAccount,
        Projection.Result liquid,
        Projection.Result brokerage,
        List<VariableSpending> variable,
        boolean variableIncluded,
        List<UnbookedOccurrence> warnings,
        int standingOrders,
        int futureBookings,
        LocalDate startMarketValueAsOf,
        Set<YearMonth> assumedMonths,
        RepaymentPlan plan,
        Long planMainAccountId,
        boolean planFailed) {}
