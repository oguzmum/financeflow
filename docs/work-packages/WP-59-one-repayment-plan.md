# WP-59: One repayment plan for everything

|                |                                                             |
| -------------- | ----------------------------------------------------------- |
| **Owner**      | `claude`                                                    |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                           |
| **Status**     | in progress                                                 |
| **Depends on** | [WP-57](WP-57-repayment-plans.md), [WP-58](WP-58-transfers-per-month.md) |

## Goal

One plan over all financings, with one scenario in force. Every page shows parts of the same calculation, and I can still try out other scenarios. Rules: [ADR-0015 §4](../adr/0015-repayment-plans.md).

## Definition of done

- [x] Where the money for a payment in one sum comes from: saved up or existing money (`V23__repayment_funding.sql`)
- [x] `GET /repayment-plan`: the plan in force
- [x] Projection follows it; a test checks that the plan's movements explain every balance
- [x] Trying out changes nothing; a preview before a scenario is put in force
- [x] Each financing shows its monthly amount and whether it is enough
- [x] Each financing is listed once, with its share of the plan; above the list one card for the plan, which is created once and then edited
- [x] The list of installments is called "Ratenübersicht", "Tilgungsplan" only means the one plan
- [x] Tests with fictional figures
- [ ] Checked by me in the browser

## Out of scope

- Changing standing orders from the plan
- The month figures below the transfers in the standing orders: they show today's orders
