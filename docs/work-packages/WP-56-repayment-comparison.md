# WP-56: Is an early repayment worth it?

|                |                                                              |
| -------------- | ------------------------------------------------------------ |
| **Owner**      | `claude`                                                     |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                            |
| **Status**     | in progress                                                  |
| **Depends on** | [WP-42](WP-42-financing.md), [WP-46](WP-46-savings-plan.md)  |

## Goal

For a running financing: compare repaying early with a savings account and with keeping the money invested, and plan the extra payment from the result (FR-PRJ-3, [ADR-0014](../adr/0014-early-repayment-comparison.md)).

## Definition of done

- [x] `RepaymentComparison` (domain), `POST /financings/{id}/repayment-comparison`, nothing stored
- [x] Page "Sondertilgung prüfen" (`/finanzierungen/:id/sondertilgung`), linked from the card "Sondertilgungen"
- [x] "Als Sondertilgung einplanen" creates the extra payment (without the fee)
- [x] Tests with fictional figures: hand-computed year, taxes, balloon payment, no balloon payment, cap at the remaining debt, break-even return, rules; API; page
- [ ] ADR-0014 accepted by me
- [ ] Checked by me in the browser

## Out of scope

- Saved scenarios, yearly repayments, moving out, part-time
- Tax allowance tracking (Freistellungsauftrag); the tax is entered

## Privacy

This repository is public: no real amounts, contracts or account names in code, tests, docs or commits.
