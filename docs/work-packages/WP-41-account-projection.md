# WP-41: Account projection

|                |                                                                                                                   |
| -------------- | ----------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                 |
| **Status**     | done                                                                                                              |
| **Depends on** | [WP-39](WP-39-standing-orders.md), [WP-40](WP-40-frontend-standing-orders.md), [WP-28](WP-28-frontend-shell.md) |

## Goal

Project each account's balance, and the total wealth, over the coming months and years (FR-PRJ-1): current balance plus the upcoming occurrences of the standing orders. Computed on every request, nothing stored ([ADR-0009](../adr/0009-standing-orders.md) §6, settles QA-5). Backend and UI in one package; the projection reuses WP-39's "occurrences for a date range" use case.

## Definition of done

- [x] **Per account:** every open account gets its own projection, main accounts and sub-accounts alike (no group sum). A transfer order lowers the source and raises the target account, so each account's projection is consistent on its own
- [x] **Totals:** besides single accounts, three sums per scope (ADR-0003; private and business never mixed, default private): **Gesamtvermögen** (all open accounts), **Liquide** (`checking`, `savings`, `cash` incl. sub-accounts), **Depots** (`brokerage`). A total is the day-by-day sum of its accounts' sequences, so transfers between included accounts cancel out (ETF savings plan Giro → Depot moves money from Liquide to Depots, Gesamtvermögen stays). Lowest balance is taken from the summed sequence. Depots count with their booked balance only (no market value until WP-49), stated on the page
- [x] **Calculation** (module `planning`, read-only, nothing stored):
  - Start: the account's balance at the end of today (`Europe/Berlin`, injected `Clock`), from the ledger's public API (ADR-0002 balance rule)
  - Plus bookings already captured with a date after today (they are real bookings and will count once their date arrives)
  - Plus every occurrence due after today up to the horizon end, with the amount valid at its due date (amount versions included). Skipped occurrences and occurrences that already have an occurrence row don't count
  - Plus **variable spending (Ø)**, see below
  - Occurrences due up to today that aren't booked (booking error, ADR-0009 §3) are **not** counted; the projection shows a warning with a link to the order instead
- [x] **Variable spending (Ø):** income and expense bookings of the account in the last 6 full calendar months that were **not** produced by a standing order (origin lookup, WP-39), net, divided by 6 (fewer months if the account is younger; none → 0 with a hint). Transfers don't count (planned ones are orders, one-offs are rare). Spread evenly over the days of each month (allocation from WP-21) so the lowest balance stays realistic. Shown as its own line "Variable Ausgaben (Ø)" with the amount and the months it's based on; a switch turns it off (default on). Computed, nothing stored
- [x] **Horizon:** selectable 6 / 12 / 24 / 60 months, default 12. Months are calendar months; the current month runs from tomorrow to its end
- [x] **Values per month:** inflows, outflows, balance at month end, and the **lowest balance within the month** (with its date). Computed from the day-by-day sequence of movements, so a dip before the salary arrives is visible
- [x] **API** (+ `api/openapi.yaml`): `GET /projection?account={id}|group={total|liquid|brokerage}&scope={private|business}&months={6|12|24|60}&variable={true|false}` → start balance and date, variable monthly amount and its basis (months), one row per month (inflows, outflows, end balance, lowest balance + date), list of unbooked past occurrences (warnings); for a total also month-end balances of Liquide and Depots. 400 for unknown/closed account, account and group together, or an invalid horizon
- [x] **Page "Prognose"** (`/prognose`, own sidebar entry below "Daueraufträge"; on the phone via "Mehr"):
  - Picker: "Gesamtvermögen", "Liquide", "Depots" on top, then the open accounts grouped by main account; scope switch Privat / Geschäftlich (default Privat); horizon switch 6 / 12 / 24 / 60 Monate, switch "Variable Ausgaben (Ø) einrechnen"
  - Summary: balance today, balance at horizon end, lowest balance in the horizon (with month)
  - Line chart of month-end balances (for Gesamtvermögen: stacked areas Liquide / Depots); a lowest balance below 0 is highlighted (negative zone/marker)
  - Table below: Monat, Eingänge, Ausgänge, Saldo Monatsende, Tiefststand (date); for Gesamtvermögen also Liquide and Depots; Eingänge/Ausgänge count only money crossing the group's border; negative values in the negative color
  - Warning card for unbooked past occurrences (same German message as WP-40, link to the order)
  - Empty state: account without standing orders and without future bookings → flat line plus hint "Keine Daueraufträge für dieses Konto" with a link to `/dauerauftraege`
  - Brokerage accounts: projection of the booked balance only, with the hint "ohne Kursentwicklung" (market value is FR-ACC-4, WP-49)
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-41: Prognose (Desktop)", "(Handy)", "Gesamtvermögen"
- [x] **Tests:** backend: month-end and leap-year due dates across the horizon, amount change in the middle of the horizon, skipped occurrence, future-dated booking, transfer on both sides, unbooked past occurrence → warning, lowest balance within a month, variable Ø (excludes standing-order bookings and transfers, short history, switch off), totals (internal transfers cancel, Giro → Depot shifts Liquide to Depots, scopes not mixed); frontend: horizon switch, table values, negative highlight, warning card, empty state
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Installments and financing (FR-PRJ-2): WP-42
- Market value of brokerage holdings (FR-ACC-4): WP-49
- What-if scenarios (e.g. "what if I raise the savings rate") and editing orders from the projection page
- Sums per main-account group, custom account selections
- Variable spending per category, seasonal patterns or a manually set amount: only one Ø over 6 months
- Comparing past projections with what really happened

## Learning goals & concepts

- Derived views vs. stored projections (QA-5): why recomputing is enough at this data size
- Day-by-day running balance vs. month-end sampling: what each one hides
- Reusing one domain use case (occurrences for a date range) for two read models (overview, projection)

## Reading

- [ADR-0009](../adr/0009-standing-orders.md) §2 (due dates), §6 (projection)
- [ADR-0002](../adr/0002-transfers-and-corrections.md) (balance rule)
- Martin Fowler: _Temporal Patterns_ (as for WP-39)

## Log

- 2026-11-18: decisions
  - **Horizon: selectable, default 12 months.** 6 / 12 / 24 / 60 covers "months and years" from FR-PRJ-1; the calculation is cheap.
  - **Chart + table, month end + lowest balance.** The month-end balance alone hides a dip before the salary arrives (e.g. a yearly insurance on the 1st, salary on the 28th).
  - **Every account on its own.** Balances are per account anyway (ADR-0002); a transfer counts on both sides, so main and sub-accounts separate cleanly. No group sum.
  - **Total wealth as well** (added after the first review): Gesamtvermögen, Liquide and Depots as sums, separate for private and business (default private). Transfers inside a sum cancel out.
  - **Own page "Prognose"** with its own sidebar entry, not a tab under Daueraufträge.
  - **Variable spending: Ø of the last 6 months.** Fixed costs are standing orders, but groceries, fuel, eating out are not; without them the main account rises by ~1.100 €/month in the projection. Ø of the non-standing-order bookings over 6 full months, switchable.
  - Also settled while specifying: future-dated bookings count; unbooked past occurrences don't count but show a warning; brokerage shows the booked balance only. No new ADR: ADR-0009 §6 already decides "computed".
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (single account desktop, sub-account on the phone, total wealth) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: built
  - **Backend** (module `planning`, read only): `Projection` (domain) computes the day-by-day running balance per calendar month from start balances and dated movements; a sum is the same calculation over several accounts, inflows/outflows net each source (booking, occurrence, day of Ø) over the included accounts, so internal transfers cancel. `VariableSpending` averages the income/expense bookings without occurrence row over the last 6 full months (fewer for a younger account, counted from the month of its first booking; rounded half-up to the cent) and spreads it per month with `Money.allocate` over the days. `ProjectionService` takes today's balances from `LedgerQueries.balances(today)`, future bookings from `account_movement`, upcoming occurrences from `StandingOrderService.occurrences` (only `planned` ones count), and unbooked past occurrences (`planned`, due between the order's `book_from` and today) as warnings with the order's `bookingError`. No migration.
  - **API:** `GET /projection` (tag `projection`) as specified; `scope` defaults to private, `months` to 12, `variable` to true; neither `account` nor `group` is also a 400. Response additionally carries `accounts` (each included account with its own start/end balance, for "Enthaltene Konten"), `standingOrders`/`futureBookings` counts (empty state) and `onlyBrokerage`. Variable spending is reported also when switched off.
  - **Page "Prognose"** (`/prognose`, sidebar below "Daueraufträge", phone via "Mehr"): view picker (sums, then accounts grouped by main account; main accounts without sub-accounts under "Weitere Konten"), scope and horizon switches, summary with the Ø switch, warning card, chart (line + dashed monthly lowest; stacked Liquide/Depots for Gesamtvermögen; area below 0 shaded, red markers for months whose lowest is negative), table (phone: rows), "Enthaltene Konten" for sums, empty-state hint with link, "ohne Kursentwicklung" note. View, scope, horizon and switch live in the URL (`?ansicht=gesamt|liquide|depots|konto-<id>&bereich=…&monate=…&variabel=aus`).
  - **Decisions:** default view is Gesamtvermögen (first entry of the picker); the account picker shows the open accounts of the selected scope, a single account brings its own scope; Liquide/Depots split by each account's own kind (so Liquide + Depots = Gesamtvermögen); lowest balance date is the first day it is reached, and for a flat month the month's first counted day.
  - **Open point:** the Ø counts every income/expense booking without an occurrence row. Bookings from before a standing order existed (migrated or captured by hand, e.g. salary, rent) have none, so for up to 6 months after setting up the orders the Ø contains them and they count twice. Fine once the history is generated by orders; otherwise an exclusion by matching order (account + category) would be a follow-up.
  - Verified: `./mvnw verify` green; backend tests (domain: horizon/current month, lowest within a month, transfers on both sides and cancelling in a sum, Ø window/short history/rounding/spread; API: month-end and leap-year due dates, amount change mid-horizon, skipped occurrence, future-dated booking, transfer, unbooked past occurrence warning, Ø excluding standing-order bookings and transfers, switch off, sums incl. Giro → Depot and scopes, 400s); frontend tests (model, summary/table/negative highlight/warning, horizon and Ø switch, empty state, Gesamtvermögen, phone rows, closed-account error). End to end in the app's Chromium pane against a throwaway database with fictional data at 1366px (light and dark) and 390px: no horizontal scroll, no console errors; fixed there: the "Enthaltene Konten" rows wrapped their amounts.
