# WP-43: Monthly account balances

|                |                                                                                                                  |
| -------------- | ---------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                         |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                |
| **Status**     | todo                                                                                                             |
| **Depends on** | [WP-25](WP-25-reporting-queries.md), [WP-28](WP-28-frontend-shell.md), [WP-41](WP-41-account-projection.md)     |

## Goal

Show the balance history of every account, and of the total wealth, at each month end (FR-OV-4): as a table and a chart, **calculated from the bookings**, no manual entry and nothing stored. The past counterpart to the projection (WP-41): same picker, same groups, same scopes. Backend and UI in one package.

## Definition of done

- [ ] **Selection:** every account on its own (main and sub-accounts, no group sum per main account), plus the three sums from WP-41 per scope (ADR-0003; private and business never mixed, default private): **Gesamtvermögen** (all accounts), **Liquide** (`checking`, `savings`, `cash` incl. sub-accounts), **Depots** (`brokerage`, booked balance only, no market value until WP-49). **Closed accounts** count too: selectable on their own (under "Geschlossen" in the picker) and included in the sums for the months they held money, otherwise past totals would be wrong
- [ ] **Calculation** (module `reporting`, CQRS-lite like WP-25: jOOQ on the ledger's tables straight into view models, read-only, nothing stored):
  - Balance of an account at a month end = ADR-0002 rule 4 over all bookings dated up to that day. The signed-movement rule stays in **one place**: the existing `LedgerQueries.balances(asOf)` and the new monthly query share it (e.g. one view or one jOOQ expression), not copied
  - One query per request: net movement per account and month, running total via window function (`SUM … OVER (PARTITION BY account ORDER BY month)`), months without bookings filled with `generate_series` so the balance carries forward
  - Per month also: **Eingänge** (income + transfers in), **Ausgänge** (expense + transfers out), **Korrekturen** (corrections, net, signed). For a sum, transfers between included accounts cancel out: Eingänge/Ausgänge count only money crossing the group's border (as in WP-41)
  - Invariant: `Saldo(m) − Saldo(m−1) = Eingänge − Ausgänge + Korrekturen` for every month and every selection
  - Range: from the first month with a booking of the selection (at most since the oldest booking, August 2019) to the **current month**, which shows the balance as of **today** (`Europe/Berlin`, injected `Clock`) and is marked "laufend". Bookings dated after today don't count (they belong to the projection). A closed account's rows end with the month it was closed
- [ ] **Range switch:** 12 Monate / 5 Jahre / Alles, default 12 Monate. Shortening the range only cuts the output, the balance still includes all earlier bookings
- [ ] **API** (+ `api/openapi.yaml`): `GET /balance-history?account={id}|group={total|liquid|brokerage}&scope={private|business}&range={12m|5y|all}` → one row per month (month, inflows, outflows, corrections, end balance, change vs. previous month, `current` flag); for a total also the month-end balances of Liquide and Depots. 400 for an unknown account, account and group together, or an invalid range
- [ ] **Page "Kontostände"** (`/kontostaende`, own sidebar entry next to "Prognose"; on the phone via "Mehr"):
  - Picker as on "Prognose" ("Gesamtvermögen", "Liquide", "Depots" on top, then the open accounts grouped by main account, then "Geschlossen"); scope switch Privat / Geschäftlich (default Privat); range switch 12 Monate / 5 Jahre / Alles
  - Summary: balance today, change over the selected range (absolute), highest and lowest month-end balance in the range (with month)
  - Line chart of month-end balances (for Gesamtvermögen: stacked areas Liquide / Depots, same look as the projection); months below 0 highlighted (negative zone)
  - Table below, newest month first: Monat, Eingänge, Ausgänge, Korrekturen (column only if any month in the range has one), Saldo Monatsende, Veränderung; for Gesamtvermögen also Liquide and Depots; current month marked "laufend"; negative values in the negative color
  - Empty state: account without bookings → hint "Noch keine Buchungen auf diesem Konto"
  - Brokerage accounts and Depots: hint "ohne Kursentwicklung" (FR-ACC-4, WP-49)
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-43: Kontostände Gesamtvermögen (Desktop)", "WP-43: Kontostände Girokonto (Handy)"
- [ ] **Tests:** backend: carry-forward through months without bookings, transfer on both sides, transfer inside a sum cancels / Giro → Depot shifts Liquide to Depots, corrections in their own column, closed account (rows end, still in the past totals), scopes not mixed, current month up to today and future-dated booking excluded, range cut keeps earlier bookings in the balance, invariant on random data (as WP-25: every month of every selection), **the last month-end balance equals `LedgerQueries.balances(today)`** for every account; frontend: range switch, table values, Korrekturen column on/off, negative highlight, empty state
- [ ] Performance: on the WP-25 benchmark dataset (150k bookings, 16 years) "Alles" for Gesamtvermögen stays below the QA-9 target; plan noted in the log
- [ ] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Manually entered balance snapshots or a reconciliation view against bank statements: corrections (FR-ACC-8) already cover "the real balance differs"; the separate Korrekturen column makes them visible
- Lowest balance within a month (only in the projection, WP-41)
- Market value of brokerage holdings (FR-ACC-4): WP-49
- Combined chart of history and projection on one page
- Sums per main-account group, custom account selections, export of the table (the full export WP-38 has the bookings)

## Learning goals & concepts

- Window functions for running totals; filling gaps with `generate_series`
- Keeping one business rule (balance) in one place across write side and read models
- Invariant-based testing of a read model (sum of the parts = the whole)

## Reading

- [ADR-0002](../adr/0002-transfers-and-corrections.md) (balance rule), [ADR-0003](../adr/0003-accounts.md) (types, scopes, closing)
- [WP-25](WP-25-reporting-queries.md) log (CQRS-lite, benchmark setup)
- PostgreSQL docs: Window Functions, `generate_series`

## Log

- 2026-11-18: decisions
  - **Own page "Kontostände"** with its own sidebar entry, not a tab under "Prognose" and not a detail view on the account list (that couldn't show sums).
  - **Same selection as the projection, plus closed accounts.** Gesamtvermögen / Liquide / Depots per scope and every account on its own; closed accounts are selectable and stay in the past totals, otherwise the history of the total wealth would jump.
  - **Range 12 Monate / 5 Jahre / Alles**, default 12; current month = balance as of today, future-dated bookings don't count.
  - **Columns:** Eingänge, Ausgänge, Korrekturen (only if any), Saldo Monatsende, Veränderung. Corrections separate because they show where the app and the bank disagreed. No lowest balance in the past.
  - Also settled: computed on every request, nothing stored (FR-OV-4 "calculated automatically", QA-5); module `reporting` like WP-25. No new ADR: ADR-0002 rule 4 and ADR-0005 (CQRS-lite) already decide it.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (total wealth on desktop, Girokonto with a negative month on the phone) reviewed and approved. Kept as its own page next to "Prognose": past = booked facts, projection = estimate; a combined page stays out of scope. Implemented by sub-agents together with the remaining packages.
