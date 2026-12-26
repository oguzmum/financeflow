# WP-57: Repayment plans

|                |                                                             |
| -------------- | ----------------------------------------------------------- |
| **Owner**      | `claude`                                                    |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                           |
| **Status**     | in progress                                                 |
| **Depends on** | [WP-42](WP-42-financing.md), [WP-49](WP-49-brokerage-holdings.md) |

## Goal

From the financings page: pick a financing, compare the scenarios of [ADR-0015](../adr/0015-repayment-plans.md) by total wealth, see the monthly transfers each one needs, and keep one as a plan that can be changed and deleted. Replaces the page of [WP-56](WP-56-repayment-comparison.md).

## Definition of done

- [x] `RepaymentScenarios` (domain), computed from balances, standing orders and schedules
- [x] Assumptions and one plan per financing stored (`V19__repayment_plan.sql`), API under `/repayment-plans`
- [x] Button "Sondertilgung planen" and the saved plans below the table of financings; page "Sondertilgung planen"
- [x] Highest wealth marked, chart, transfers per period, warnings
- [x] Compared until a new loan is paid off; no winner within 500 €; spending account (`V20__repayment_spending_account.sql`)
- [x] Table with every month until the financing ends
- [x] Wealth without debts in chart and tables; what to set aside per month and purpose, one-off payments included
- [x] Budget per period from standing orders and financings: do the amounts fit?
- [x] WP-56 page and endpoint removed
- [x] Tests with fictional figures
- [ ] Checked by me in the browser

## Out of scope

- Changing standing orders from the plan, car value, tax allowance, several plans per financing

## Privacy

This repository is public: no real amounts, contracts or account names in code, tests, docs or commits.
