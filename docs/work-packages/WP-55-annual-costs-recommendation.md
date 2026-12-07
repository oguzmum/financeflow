# WP-55: Bug – transfer recommendation lands on the wrong account

|                |                                                                                                   |
| -------------- | ------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                 |
| **Status**     | in progress                                                                                              |
| **Depends on** | [WP-39](WP-39-standing-orders.md), [WP-40](WP-40-frontend-standing-orders.md)                     |

## Problem

The standing-orders overview (account Girokonto) shows the recommendation card ("Übertrag pro Monat / Empfehlung (Summe ÷
12) / Zahlt daraus") for **Zweitkonto**, which is my fun-money account. It shows nothing for **Jährliche Kosten**, the account
the recommendation was built for (WP-39: "for the annual-costs sub-account the overview shows a recommendation (sum of
the marked yearly costs / 12) next to the actual standing order").

## Cause

ADR-0009 made the rule generic on purpose ("without a special flag"): `MonthlyOverview.recommendations(...)`
(`src/main/java/financeflow/planning/domain/MonthlyOverview.java`) builds a recommendation for **every** transfer
target that pays at least one expense order. With real data (names and amounts here are invented) that goes wrong twice:

| Order               | Kind     | From | To / interval          | Amount   |
| ------------------- | -------- | ---- | ---------------------- | -------- |
| Freizeit          | transfer | Girokonto  | → Zweitkonto, monthly         | 100,00 € |
| Rücklage   | transfer | Girokonto  | → Jährliche Kosten     | 30,00 €  |
| Streaming       | expense  | Zweitkonto  | monthly                | 10,00 €  |
| Automobilclub                | expense  | Girokonto  | yearly                 | 60,00 €  |
| Kfz Steuer          | expense  | Girokonto  | yearly                 | 120,00 € |
| Haftpflicht         | expense  | Girokonto  | yearly                 | 84,00 €  |
| Verein              | expense  | Girokonto  | yearly, ended 2026-12-05 | 40,00 € |

1. **Zweitkonto gets a card** only because a subscription (Streaming) is paid from it. A fun-money account that happens
   to pay a subscription is not a reserve; the "recommended" 10,00 € next to 100,00 € is meaningless.
2. **Jährliche Kosten gets no card**, because no expense order is paid *from* it: the yearly costs are booked from Girokonto.

## How it works in real life

The yearly costs are **debited from the main account (Girokonto)**. The money sits in Jährliche Kosten until then; when a
yearly cost is due, I transfer it back from Jährliche Kosten to Girokonto. So the costs are never standing orders *of* the
reserve account – "expense orders paid from the target" can't find them.

## Fix

- **Mark the reserve account** instead of guessing: a flag on the account, `account.annual_costs_reserve boolean`
  (default false, at most one account: partial unique index `WHERE annual_costs_reserve`), a checkbox
  "Konto für jährliche Kosten" in the account form. Marking another account moves the mark (or the API refuses with a
  clear message – implementer's choice, say which in the log).
- **Recommendation only for transfers into the marked account.** Every other target (Zweitkonto, Notgroschen, …) gets neither
  card nor "Empfehlung" tag. No marked account → no recommendation at all.
- **Which costs count (D2):** all expense orders **not ended today with an interval other than monthly** (quarterly,
  half-yearly, yearly), **on any account**. Sum = Σ amount valid today × occurrences per year, recommendation = sum / 12
  rounded half up (as before). "Zahlt daraus" lists these orders; with the account they're debited from if that isn't
  the overview's account.
- `actualMonthly` unchanged: the transfer orders from the overview's account into the marked account.
- ADR-0009: amend the "Recommendation for transfers into an account" bullet (generic → marked account, non-monthly
  expense orders on any account) and note why (real data, this WP).
- Contract (`api/openapi.yaml`): `Account` / account input get `annualCostsReserve`; `TransferRecommendation`
  unchanged.

## Definition of done

- [x] D1 decided
- [x] D2 decided
- [x] Migration + account flag (API, account form checkbox)
- [x] `MonthlyOverview` recommends only for the marked account, costs = non-monthly expense orders on any account
- [x] Tests: `MonthlyOverviewTest` – an unmarked transfer target that pays an expense order gets no recommendation;
      the marked account gets one with the non-monthly orders of other accounts; monthly and ended orders don't count;
      no marked account → none. `AccountsApiIT` (flag, only one marked), `StandingOrdersApiIT` shape; frontend tests:
      checkbox in the account form, no card/tag for an unmarked target
- [x] Real data: mark Jährliche Kosten; the Girokonto overview shows the card for Jährliche Kosten (Automobilclub 60,00 + Kfz Steuer
      120,00 + Haftpflicht 84,00 = 264,00 €/year → **22,00 €/month** recommended vs. 30,00 € actual) and none for Zweitkonto
- [ ] Checked by me in the browser

## Decisions

| #  | Question                                                    | Decision                                                                              |
| -- | ----------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| D1 | Where are the yearly costs paid from?                        | 2026-12-07: from Girokonto; transferred back from Jährliche Kosten when due. Mark the account in the UI |
| D2 | Which orders count?                                          | 2026-12-07: non-monthly expense orders on any account count automatically, no per-order flag |

## Side notes (not part of the fix)

- Two orders looked like duplicates; to be checked in the app.

## Log

- 2026-12-07: built
  - **Schema:** V17 `account.annual_costs_reserve boolean NOT NULL DEFAULT false`, partial unique index (at most one).
  - **Backend:** `AccountService.setAnnualCostsReserve` – marking moves the mark (the other account loses it, no
    error); a closed account can't be marked (`ACCOUNT_INVALID`). `annualCostsReserve` on `Account` (always),
    `AccountCreate` and `AccountUpdate` (absent keeps it). `MonthlyOverview.compute(..., annualCostsAccountId)`:
    recommendation only for transfers from the overview's account into the marked account; costs = expense orders not
    ended today with an interval other than monthly, on any account; no marked account → no recommendation.
    `PaidFromItem.account` = the account the order is debited from. ADR-0009 amended.
  - **Frontend:** checkbox "Konto für jährliche Kosten" in the account form (hidden for closed accounts unless set),
    "Konto für jährliche Kosten" in the account panel's context line, the recommendation card shows "· von Girokonto" for
    orders debited from another account than the overview's.
  - **Tests:** `MonthlyOverviewTest` (marked account with non-monthly orders of every account, no mark → none, an
    unmarked target that pays a monthly subscription → none, no transfer into the marked account → none),
    `AccountsApiIT` (mark on create, moving, absent keeps, false removes, closed refused), `StandingOrdersApiIT` (none
    before marking, then the card incl. `paidFrom.account`).
  - Verified: `./mvnw verify` green (326 integration tests, incl. `npm run check`), 392 frontend tests. Real data
    (local image, after a dump): V17 applied, Jährliche Kosten marked, Girokonto overview recommends 22,00 € (Automobilclub, Kfz
    Steuer, Haftpflicht, all "von Girokonto") next to the actual 30,00 €; no recommendation on Zweitkonto, Notgroschen, Sparrate.
