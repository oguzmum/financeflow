# ADR-0015: Repayment plans, scenarios compared by total wealth

- **Status:** Accepted
- **Date:** 2026-12-26, extended 2027-01-02 (§2b, §4)
- **Supersedes:** [ADR-0014](0014-early-repayment-comparison.md)
- **Related:** FR-PRJ-3, ADR-0001, ADR-0009, ADR-0010, ADR-0011, WP-57, WP-58, WP-59

## Context

- ADR-0014 compared what becomes of **one amount**. My question is different: with which plan do I have the **highest wealth** when the financing ends, and what do I have to transfer every month for it?
- My spreadsheet answers that with four scenarios. The app already knows balances, standing orders and schedules, so nothing of that should be typed in again.

## Options considered

| Question | Chosen (decided with me) | Not chosen |
|---|---|---|
| What is compared | **Total private wealth**, minus remaining debts and the tax on depot gains | One amount (ADR-0014) |
| Until when | **End of the month of the last payment without the plan**; if a scenario needs a new loan, **until that is paid off**. The same for every scenario | A free horizon |
| Living costs | **A fixed monthly amount** I enter, plus the transfers to an account I name as spent | The average (Ø) of the projection |
| Money not saved for the balloon | **Invested**, a share stays in savings | Spent (that scenario would always lose) |
| Car value | **Left out**: the same in every scenario | Estimated value and depreciation |
| Storage | **One plan per financing**, editable and deletable; one row of assumptions | Only the resulting extra payments |

## Decision

### 1. Scenarios

| Scenario | Only with a balloon payment | What happens |
|---|---|---|
| `finance` | yes | Invest; a new loan covers what is missing for the balloon payment |
| `save` | yes | Save what the balloon payment needs, invest the rest |
| `continue` | without one | Keep paying |
| `once` | | One extra payment |
| `yearly` | | The one-off extra payment plus one every year on the same day |

### 2. Calculation (`RepaymentScenarios`, month by month, nothing stored)

1. **Start:** today's balances; depots at market value (ADR-0011). Rest of the current month: what is due after today, without growth.
2. **Every following month, in order:** growth (depots: return, `savings` accounts: interest, both as an effective monthly rate), future bookings, standing orders, payments of all financings, living costs.
3. **The monthly amount** replaces the monthly transfers from the main account into the reserve and savings accounts. It goes to the chosen account in the chosen first month, then to the reserve until its target is reached, then to **other financings due in one payment** (the earliest first, the same whole-euro amount every month until the one before it is due), then it is split between savings and depot.
4. **Split:** `finance`/`continue`: the entered share goes to savings. Others: from one goal to the next (yearly extra payment, balloon payment) the smallest whole-euro amount that leaves none of them shorter of money than saving everything would; a drop below 10 € is ignored. For `save` it can be overridden.
5. **Extra payments:** the one-off comes from the source account, the yearly ones from savings above the reserve and what is set aside for one-off payments, then from the source. What is missing comes from the main account and is reported. The fee is added; selling from a depot costs the tax on the share of gains sold.
6. **Installments no longer due** after an early payoff go to savings.
7. **Balloon payment:** from savings above the reserve and what is set aside; the rest is a new loan.
8. **After the balloon payment**, only if a scenario needs a new loan: all scenarios run on until it is paid off, so its interest counts. Everyone has the same money: who pays less than the highest new installment invests the difference. The monthly amount is split as in `finance`.
9. **Wealth** = balances − tax on the depots' gains − remaining debts of all private financings − what is left of the new loan.
10. **Spending account:** its monthly transfers are gone in the same month, except what the account's own planned payments need.

### 2a. Reading the result

- Scenarios less than **500 €** below the best one count as practically equal; then no winner is named.
- Wealth on the page is **the money on accounts and in depots**, without debts, so it starts at what the rest of the app shows. Only the final figure, which decides, is after tax and debts. A line says what is left to refinance when the financing ends.
- Chart and month table show that money: all scenarios, or one with its accounts.
- A savings table shows per period what to set aside for the depot, each one-off payment, the reserve and the financing, although some share an account. Below it: the goal of each amount and until when.
- Below it the budget of the main account per period, for its **tightest month**: income − costs − installments − living costs − savings, from the standing orders and financings with today's amounts. Rarer costs count as a monthly share, and what the regular transfer to the annual-costs account pays comes off them. The sums also stand next to the savings table's total.

### 2b. Transfers per month, automatic amount (WP-58)

- **The monthly amount can be empty = automatic.** Then it is what the month leaves on the main account (income − costs − installments − standing transfers − living costs) minus a buffer, rounded down to 10 €. If a cost ends, the amount rises by itself. A fixed amount works as before.
- **Annual costs:** orders that are due less often than monthly are paid back from the account marked for them (WP-55), as far as it has money. An automatic amount fills that account first: a twelfth of the next year's costs, or more if one of them would come up short. A transfer only counts for costs from the following month on.
- **The current month** is part of an automatic plan as long as none of its replaced transfers is due yet. Otherwise it starts next month.
- **Each month** lists what goes where with the balance at its end, and the single transfers it needs (annual costs, one-off payments, extra payments, balloon payment). If several goals share an account, each balance is only that goal's share.
- Shown on the repayment plan page for every scenario, and for the saved plan in the month view of the standing orders.

### 3. Plan and extra payments

- Saving a plan with `once` or `yearly` writes its future extra payments, marked `from_plan`. They count in schedule and projection like any other.
- Changing or deleting the plan replaces or removes only **future** marked ones. Past ones and those entered by hand stay.
- A marked extra payment can't be changed on its own. A date that already has one entered by hand is refused.
- Standing orders are never changed; the scenario lists the transfers per period next to today's amounts.

### 4. One plan over all financings (WP-59)

- **Each financing has its own setting, together they are one plan:** a scenario for financings with installments; for a payment in one sum (one-off financing, or the balloon payment of a financing that isn't the compared one) where its money comes from: **saved up monthly** (on the savings account or one of its own) or **existing money** (`repayment_funding`). Everything else keeps paying its installments.
- **One scenario is in force.** Comparing computes one financing's scenarios while the others stay as set, so there are no combinations. Trying something out saves nothing; before a scenario is put in force, the page shows what changes. Assumptions are saved on their own only while no plan is in force.
- **`RepaymentPlanService.active` is the one calculation.** It follows the chosen scenario of the financing with a balloon payment, else the longest one. Financings, the month view of the standing orders and the projection only show parts of it.
- **Projection:** the plan's own movements (`Result.movements()`) take the place of the standing orders it replaces. Its living costs replace the main account's average (Ø), its interest that of savings accounts. So these balances are the same as in the plan. Depots still have no price development there (ADR-0011).
- An account of its own counts with what is already on it. On a shared account nobody knows what the money is for, so a share starts at 0.
- A plan that can't be computed any more (e.g. closed account) is named and left out; the projection then shows the standing orders.
- Not covered: if another financing's plan is to finance its balloon payment, the new loan isn't part of the calculation.

## Consequences

- **Positive:** one answer in one figure; the transfers follow from it; ADR-0010 §4 stays as it is, debts are subtracted only here.
- **Negative / accepted trade-offs:**
  - Constant return and interest; the winner can change with the assumptions.
  - Months, not days: a balance can dip below zero within a month unnoticed.
  - Interest isn't taxed, the tax allowance isn't considered.
  - An extra payment is booked on the financing's account without the fee; the money has to be transferred there before.
