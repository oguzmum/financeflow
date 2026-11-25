# WP-43: Monthly account balances

|                |                                                                                                                  |
| -------------- | ---------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                         |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                |
| **Status**     | done                                                                                                             |
| **Depends on** | [WP-25](WP-25-reporting-queries.md), [WP-28](WP-28-frontend-shell.md), [WP-41](WP-41-account-projection.md)     |

## Goal

Show the balance history of every account, and of the total wealth, at each month end (FR-OV-4): as a table and a chart, **calculated from the bookings**, no manual entry and nothing stored. The past counterpart to the projection (WP-41): same picker, same groups, same scopes. Backend and UI in one package.

## Definition of done

- [x] **Selection:** every account on its own (main and sub-accounts, no group sum per main account), plus the three sums from WP-41 per scope (ADR-0003; private and business never mixed, default private): **Gesamtvermögen** (all accounts), **Liquide** (`checking`, `savings`, `cash` incl. sub-accounts), **Depots** (`brokerage`, booked balance only, no market value until WP-49). **Closed accounts** count too: selectable on their own (under "Geschlossen" in the picker) and included in the sums for the months they held money, otherwise past totals would be wrong
- [x] **Calculation** (module `reporting`, CQRS-lite like WP-25: jOOQ on the ledger's tables straight into view models, read-only, nothing stored):
  - Balance of an account at a month end = ADR-0002 rule 4 over all bookings dated up to that day. The signed-movement rule stays in **one place**: the existing `LedgerQueries.balances(asOf)` and the new monthly query share it (e.g. one view or one jOOQ expression), not copied
  - One query per request: net movement per account and month, running total via window function (`SUM … OVER (PARTITION BY account ORDER BY month)`), months without bookings filled with `generate_series` so the balance carries forward
  - Per month also: **Eingänge** (income + transfers in), **Ausgänge** (expense + transfers out), **Korrekturen** (corrections, net, signed). For a sum, transfers between included accounts cancel out: Eingänge/Ausgänge count only money crossing the group's border (as in WP-41)
  - Invariant: `Saldo(m) − Saldo(m−1) = Eingänge − Ausgänge + Korrekturen` for every month and every selection
  - Range: from the first month with a booking of the selection (at most since the oldest booking, August 2019) to the **current month**, which shows the balance as of **today** (`Europe/Berlin`, injected `Clock`) and is marked "laufend". Bookings dated after today don't count (they belong to the projection). A closed account's rows end with the month it was closed
- [x] **Range switch:** 12 Monate / 5 Jahre / Alles, default 12 Monate. Shortening the range only cuts the output, the balance still includes all earlier bookings
- [x] **API** (+ `api/openapi.yaml`): `GET /balance-history?account={id}|group={total|liquid|brokerage}&scope={private|business}&range={12m|5y|all}` → one row per month (month, inflows, outflows, corrections, end balance, change vs. previous month, `current` flag); for a total also the month-end balances of Liquide and Depots. 400 for an unknown account, account and group together, or an invalid range
- [x] **Page "Kontostände"** (`/kontostaende`, own sidebar entry next to "Prognose"; on the phone via "Mehr"):
  - Picker as on "Prognose" ("Gesamtvermögen", "Liquide", "Depots" on top, then the open accounts grouped by main account, then "Geschlossen"); scope switch Privat / Geschäftlich (default Privat); range switch 12 Monate / 5 Jahre / Alles
  - Summary: balance today, change over the selected range (absolute), highest and lowest month-end balance in the range (with month)
  - Line chart of month-end balances (for Gesamtvermögen: stacked areas Liquide / Depots, same look as the projection); months below 0 highlighted (negative zone)
  - Table below, newest month first: Monat, Eingänge, Ausgänge, Korrekturen (column only if any month in the range has one), Saldo Monatsende, Veränderung; for Gesamtvermögen also Liquide and Depots; current month marked "laufend"; negative values in the negative color
  - Empty state: account without bookings → hint "Noch keine Buchungen auf diesem Konto"
  - Brokerage accounts and Depots: hint "ohne Kursentwicklung" (FR-ACC-4, WP-49)
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-43: Kontostände Gesamtvermögen (Desktop)", "WP-43: Kontostände Girokonto (Handy)"
- [x] **Tests:** backend: carry-forward through months without bookings, transfer on both sides, transfer inside a sum cancels / Giro → Depot shifts Liquide to Depots, corrections in their own column, closed account (rows end, still in the past totals), scopes not mixed, current month up to today and future-dated booking excluded, range cut keeps earlier bookings in the balance, invariant on random data (as WP-25: every month of every selection), **the last month-end balance equals `LedgerQueries.balances(today)`** for every account; frontend: range switch, table values, Korrekturen column on/off, negative highlight, empty state
- [x] Performance: on the WP-25 benchmark dataset (150k bookings, 16 years) "Alles" for Gesamtvermögen stays below the QA-9 target; plan noted in the log
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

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
- 2026-11-25: built
  - **Backend** (module `reporting`, read only, no migration): `BalanceHistoryReport` runs one jOOQ query per request on the ledger's `account_movement` view joined to `booking` (for the kind), so the signed-movement rule stays where `LedgerQueries.balances(asOf)` reads it. Net movement, inflows, outflows, corrections (net and count) per account and month index; a gap-free `generate_series` from the selection's first booking month to the last month, cross-joined with the accounts; running balance with `SUM(net) OVER (PARTITION BY account ORDER BY month)`; the output is cut to the range afterwards (plus the month before it for the opening balance). Java sums the accounts per month (and Liquide/Depots for Gesamtvermögen). A transfer counts as internal when both its accounts are in the selection, then it is in neither inflows nor outflows.
  - **API:** `GET /balance-history` (tag `balance-history`) as specified; reuses the `ProjectionGroup` and `TrendRange` schemas (`12m`/`5y`/`all`), `scope` defaults to private, `range` to 12m, neither `account` nor `group` is also a 400. Months come oldest first; the response also carries `openingDate`/`openingBalance` (month end before the first row, 0 before the first booking; for Gesamtvermögen split into `openingLiquid`/`openingBrokerage`), `hasCorrections` (a correction booking in the range, even if it nets to 0), the included accounts and `withoutMarketValue`.
  - **Page "Kontostände"** (`/kontostaende`, sidebar between "Daueraufträge" and "Prognose" as in the design, phone via "Mehr"): the projection's picker plus "Geschlossen" (`Name (bis MM/JJJJ)`), scope and range switches; summary (today, change since the opening date, highest and lowest month end with month), chart (line; stacked Liquide/Depots for Gesamtvermögen; negative zone and markers), table newest first (Korrekturen only if `hasCorrections`, Liquide/Depots for Gesamtvermögen, "laufend" tag), rows on the phone, empty-state and "ohne Kursentwicklung" hints. View, scope and range live in the URL (`?ansicht=…&bereich=…&zeitraum=12m|5j|alles`).
  - **Decisions:** a closed account's range counts back from its closing month (12 Monate of an account closed in 2024 shows its last 12 months, not an empty page); highest/lowest include the running month; the summary is computed in the frontend from the rows.
  - **Performance:** `ReportingBenchmarkIT` (150k bookings, 16 years) now also measures the history: Gesamtvermögen "Alles" p50 79 ms / p95 99 ms, one account 12 Monate p95 24 ms (MacBook under parallel build load); the plan aggregates the view once (~170k movement rows) and windows ~2.3k account-month rows, so no index or materialized view. In that run `statistics.year(EXPENSE, current)` (WP-44) hit p95 424 ms once under the parallel builds; unrelated to this package, to re-check on the reference machine.
  - Verified: `./mvnw verify` green; backend tests (carry-forward, transfer on both sides, internal transfer cancels and Giro → Depot shifts Liquide to Depots, corrections in their own column, closed account rows end and stay in the past totals, scopes, current month up to today and future-dated booking excluded, range cut keeps earlier bookings, invariant on random data for every month of every selection, last month end = `LedgerQueries.balances(today)` per account; API shape and 400s); frontend tests (model, summary/table/negative highlight, range switch, Korrekturen column on/off, Gesamtvermögen, empty state, phone rows). End to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px: no horizontal scroll, no console errors; fixed there: the chart card stretched to fill the page (the projection's flex class), zero flows on the phone rows now show a dash.
