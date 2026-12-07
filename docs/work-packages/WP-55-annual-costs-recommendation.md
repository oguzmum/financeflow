# WP-55: Bug – transfer recommendation lands on the wrong account

|                |                                                                                                   |
| -------------- | ------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                 |
| **Status**     | in progress                                                                                              |
| **Depends on** | [WP-39](WP-39-standing-orders.md), [WP-40](WP-40-frontend-standing-orders.md)                     |

## Problem

The standing-orders overview (account ING) shows the recommendation card ("Übertrag pro Monat / Empfehlung (Summe ÷
12) / Zahlt daraus") for **C24**, which is my fun-money account. It shows nothing for **Jährliche Kosten**, the account
the recommendation was built for (WP-39: "for the annual-costs sub-account the overview shows a recommendation (sum of
the marked yearly costs / 12) next to the actual standing order").

## Cause

ADR-0009 made the rule generic on purpose ("without a special flag"): `MonthlyOverview.recommendations(...)`
(`src/main/java/financeflow/planning/domain/MonthlyOverview.java`) builds a recommendation for **every** transfer
target that pays at least one expense order. With the real data (2026-12-07) that goes wrong twice:

| Order               | Kind     | From | To / interval          | Amount   |
| ------------------- | -------- | ---- | ---------------------- | -------- |
| Spasskonto          | transfer | ING  | → C24, monthly         | 150,00 € |
| jaherliche kosten   | transfer | ING  | → Jährliche Kosten     | 46,00 €  |
| UCI Unlimited       | expense  | C24  | monthly                | 22,90 €  |
| ADAC                | expense  | ING  | yearly                 | 94,00 €  |
| BMW Steuer          | expense  | ING  | yearly                 | 139,00 € |
| Cenaze Fond         | expense  | ING  | yearly                 | 89,90 €  |
| Verein              | expense  | ING  | yearly, ended 2026-12-05 | 56,00 € |

1. **C24 gets a card** only because a subscription (UCI Unlimited) is paid from it. A fun-money account that happens
   to pay a subscription is not a reserve; the "recommended" 22,90 € next to 150,00 € is meaningless.
2. **Jährliche Kosten gets no card**, because no expense order is paid *from* it: the yearly costs are booked from ING.

## How it works in real life

The yearly costs are **debited from the main account (ING)**. The money sits in Jährliche Kosten until then; when a
yearly cost is due, I transfer it back from Jährliche Kosten to ING. So the costs are never standing orders *of* the
reserve account – "expense orders paid from the target" can't find them.

## Fix

- **Mark the reserve account** instead of guessing: a flag on the account, `account.annual_costs_reserve boolean`
  (default false, at most one account: partial unique index `WHERE annual_costs_reserve`), a checkbox
  "Konto für jährliche Kosten" in the account form. Marking another account moves the mark (or the API refuses with a
  clear message – implementer's choice, say which in the log).
- **Recommendation only for transfers into the marked account.** Every other target (C24, Notgroschen, …) gets neither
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
- [x] Real data: mark Jährliche Kosten; the ING overview shows the card for Jährliche Kosten (ADAC 94,00 + BMW Steuer
      139,00 + Cenaze Fond 89,90 = 322,90 €/year → **26,91 €/month** recommended vs. 46,00 € actual) and none for C24
- [ ] Checked by me in the browser

## Decisions

| #  | Question                                                    | Decision                                                                              |
| -- | ----------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| D1 | Where are the yearly costs paid from?                        | 2026-12-07: from ING; transferred back from Jährliche Kosten when due. Mark the account in the UI |
| D2 | Which orders count?                                          | 2026-12-07: non-monthly expense orders on any account count automatically, no per-order flag |

## Side notes (not part of the fix)

- There is an account **Spaßkonto** next to **C24**, but the transfer "Spasskonto" goes to C24. Left over from the
  migration?
- **Cenaze Fond** (yearly, 89,90 €) and **Ditib Cenaze Fond** (monthly, 89,90 €) – the same thing twice?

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
    "Konto für jährliche Kosten" in the account panel's context line, the recommendation card shows "· von ING" for
    orders debited from another account than the overview's.
  - **Tests:** `MonthlyOverviewTest` (marked account with non-monthly orders of every account, no mark → none, an
    unmarked target that pays a monthly subscription → none, no transfer into the marked account → none),
    `AccountsApiIT` (mark on create, moving, absent keeps, false removes, closed refused), `StandingOrdersApiIT` (none
    before marking, then the card incl. `paidFrom.account`).
  - Verified: `./mvnw verify` green (326 integration tests, incl. `npm run check`), 392 frontend tests. Real data
    (local image, after a dump): V17 applied, Jährliche Kosten marked, ING overview recommends 26,91 € (ADAC, BMW
    Steuer, Cenaze Fond, all "von ING") next to the actual 46,00 €; no recommendation on C24, Notgroschen, Sparrate.
