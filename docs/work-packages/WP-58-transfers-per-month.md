# WP-58: What to transfer in each month

|                |                                                             |
| -------------- | ----------------------------------------------------------- |
| **Owner**      | `claude`                                                    |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                           |
| **Status**     | in progress                                                 |
| **Depends on** | [WP-55](WP-55-annual-costs-recommendation.md), [WP-57](WP-57-repayment-plans.md) |

## Goal

For any month I see which transfers to make, what changed since the month before and what is on each pot afterwards, as in my spreadsheet. No page of its own: in the month view of the standing orders and on the repayment plan page. Rules: [ADR-0015 §2b](../adr/0015-repayment-plans.md).

## Definition of done

- [x] Automatic monthly amount with a buffer (`V22__repayment_automatic_amount.sql`)
- [x] Annual costs are paid from their account, which is filled in time
- [x] Transfers and balances per month in the API (`months`)
- [x] Card "Das überweist du" on both pages
- [x] Tests with fictional figures
- [ ] Checked by me in the browser

## Out of scope

- A page of its own, an editor for goals, changing standing orders from the plan
- The projection page: done in [WP-59](WP-59-one-repayment-plan.md)
