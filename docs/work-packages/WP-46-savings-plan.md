# WP-46: Savings plan & compound interest

|                |                                                                                                                                         |
| -------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                                                |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                       |
| **Status**     | done                                                                                                                                    |
| **Depends on** | [WP-21](WP-21-money-type.md), [WP-28](WP-28-frontend-shell.md), [WP-39](WP-39-standing-orders.md)                                       |

## Goal

Replace the ETF sheet of the Excel workbook (FR-ETF-1…3): a list of the ETFs I hold or plan with a target percentage, the monthly savings rate split into € per ETF, and a compound interest calculator that compares several savings rates over 3 to 40 years. One page "Sparplan". The ETF list is stored; allocation and compound interest are **computed on request** in the backend, nothing else is stored.

## Definition of done

- [x] **ETF list** (module `planning`, migration `V?__savings_plan.sql`): table `savings_plan_etf` with `id`, `name` (1–60, unique case-insensitive), `isin` (optional, 12 characters, format + check digit validated, unique if set), `status` (`held` / `planned`), `target_permille` (integer 0–1000, shown as % with one decimal), `position` (sort order), `note` (optional). The sum of all `target_permille` must be **exactly 1000** (100,0 %); checked in the service on every save, the list is saved **as a whole** (one transaction), so it is never stored half-changed. An ETF with 0 % stays in the list (e.g. held, no longer saved into) and gets 0 €. An empty list is valid
- [x] **Savings rate default:** sum of the current amounts (amount version valid today, ADR-0009) of all active **monthly transfer** standing orders whose target is an open private `brokerage` account. Non-monthly ones are not counted; if any exist the page says "n nicht-monatliche Daueraufträge aufs Depot nicht eingerechnet". No standing order → default empty. The rate can be overwritten on the page; the overwrite is **not stored** (lives in the URL)
- [x] **Allocation** (FR-ETF-2): rate × target share, **whole euros**, largest remainder method (`Money.allocate` from WP-21, applied to the rate in whole euros), so the € per ETF add up to the rate exactly. A rate with cents: the cent remainder goes to the ETF with the largest share (first by `position` on a tie). Rounded once, at the end (ADR-0001 §6). List empty or not at 100,0 % → no allocation, hint instead
- [x] **Compound interest** (FR-ETF-3):
  - Inputs: start capital (default: booked balance today of all open private `brokerage` accounts, hint "gebuchter Stand, ohne Kursentwicklung" until WP-49; editable), expected return p.a. (−10,0 … 20,0 %, one decimal, default 7,0 %), 1–4 monthly savings rates to compare (default: the rate from above; "Rate hinzufügen" up to 4)
  - Model: contribution at the **end of each month**, effective monthly rate `m = (1 + r)^(1/12) − 1`, value after month k = value(k−1) × (1 + m) + rate. No taxes, no inflation, no TER, no rate increase (out of scope). Computed in `BigDecimal` (`m` from `Math.pow` converted with 16 significant digits, enough for cents over 480 months); each shown value rounded half-up to cents once
  - Output per rate and horizon **3, 5, 10, 15, 30, 40 years**: end value, paid in (start capital + rates), gain (end value − paid in). Plus month-end values per year for the chart
- [x] **API** (+ `api/openapi.yaml`):
  - `GET /savings-plan` → ETF list (in `position` order), sum in ‰, savings rate default and the number of ignored non-monthly orders, start capital default
  - `PUT /savings-plan` → replaces the whole list; 400 with a field message if the sum ≠ 100,0 %, a name/ISIN is duplicate or invalid, or a percentage is out of range
  - `GET /savings-plan/allocation?rate={cents}` → € per ETF (cents, whole euros except the remainder rule), sum; 400 for rate ≤ 0 or list not at 100 %
  - `GET /savings-plan/compound?start={cents}&return={permille}&rates={cents,…}` → per rate: rows for the six horizons and yearly values up to 40 years; 400 for 0 or > 4 rates, rate < 0, start < 0, return out of range
- [x] **Page "Sparplan"** (`/sparplan`, own sidebar entry below "Prognose"; on the phone via "Mehr"):
  - **ETF-Aufteilung:** table Name (ISIN small below), Status (Badge "gehalten" / "geplant"), Ziel-%, € pro Monat; footer with the sum of the percentages (red with "noch x,x % offen" / "x,x % zu viel" until it's 100,0 %) and the rate. Edit mode for the whole list (add, remove, reorder, change %); "Speichern" disabled until 100,0 %. Above the table: input "Monatliche Sparrate" with the default and its source ("aus 2 Daueraufträgen aufs Depot"), link "zurücksetzen" if overwritten
  - Stacked bar of the target shares (one segment per ETF, chart palette), labels with name and %
  - **Zinseszins:** inputs start capital, return p.a., rates (chips, add/remove); table horizons (rows) × rates (columns) with end value large, paid in and gain small below; line chart of the yearly values up to 40 years, one line per rate; for the first rate also stacked areas "Eingezahlt" / "Ertrag"
  - Note below the calculator: "Annahme: konstante Rendite, Einzahlung am Monatsende, ohne Steuern, Kosten und Inflation."
  - Empty state: no ETF yet → hint with "ETF hinzufügen"; the calculator still works without a list
  - Phone: sections stacked; ETF table as a list (name, %, €); comparison table as one card per horizon with the rates below each other; no horizontal page scroll
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-46: Sparplan (Desktop)", "WP-46: Aufteilung bearbeiten (Handy)"
- [x] **Tests:** backend: sum must be exactly 1000 ‰ (999 and 1001 rejected, whole list saved or nothing), ISIN check digit, duplicate name; allocation never loses or creates a euro (property test like WP-21), 0 % gets 0 €, cent remainder to the largest share, tie by position; savings rate default (monthly transfer into brokerage only, amount version valid today, closed/business depots and ended orders excluded, non-monthly counted as ignored); compound interest against hand-computed values and the closed formula `FV = S·(1+m)^n + R·((1+m)^n − 1)/m` (deviation ≤ 1 ct), return 0 % = start + n × rate, negative return, 480 months; frontend: sum footer and save disabled, URL state for rate/return/rates, add/remove rate chips, empty state, phone layout
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Holdings, units, prices, market value (FR-ACC-4): [WP-49](README.md). WP-49 may reference `savings_plan_etf` as its instrument list
- Comparing target vs. actual allocation, rebalancing proposals
- Taxes (Abgeltungsteuer, Vorabpauschale, Freibetrag), TER, inflation, yearly increase of the rate (Dynamik)
- Storing calculator scenarios; history of the target percentages
- Creating or changing the standing order from this page (that's WP-40)
- Price feeds or ETF data lookups by ISIN (C-4)

## Learning goals & concepts

- Splitting money by ratios without losing a unit (largest remainder) at a coarser granularity than cents
- Compound interest with regular contributions: nominal vs. effective monthly rate, and the closed formula as a test oracle
- `BigDecimal` and non-integer powers: where a `double` is good enough and where rounding happens
- Aggregate invariant (sum = 100 %) enforced by saving the list as a whole

## Reading

- [ADR-0001](../adr/0001-money-representation.md) §6–7 (round once, allocation), [WP-21](WP-21-money-type.md) log (`Money.allocate`)
- [ADR-0009](../adr/0009-standing-orders.md) (amount versions, which order is "active")
- Any textbook page on the future value of an annuity (Rentenendwert, nachschüssig)

## Log

- 2026-11-18: decisions
  - **Savings rate from the standing orders, editable:** default = monthly transfer standing orders into the depot; the page can overwrite it, the overwrite isn't stored.
  - **Whole euros per ETF**, largest remainder, the sum equals the rate exactly. Brokers' savings plans run in whole euros.
  - **Simple compound interest model plus start capital:** start capital = booked depot balance (editable), contribution at month end, effective monthly rate from the return p.a. No taxes, inflation, costs or rate increase.
  - **Backend computes, only the ETF list is stored.** Module `planning`; compared rates (up to 4) live in the URL. Percentages with one decimal, stored as ‰, sum exactly 100,0 %.
  - No new ADR: ADR-0001 (rounding, allocation), ADR-0005 (module) and ADR-0009 (standing orders) already cover it.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (desktop page with allocation and compound interest for three rates, edit mode at 95,0 % on the phone) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: built
  - **Backend** (module `planning`, migration `V8__savings_plan.sql`): table `savings_plan_etf`; name unique ignoring case via a stored generated `name_key`, ISIN and position unique; all three unique constraints `DEFERRABLE INITIALLY DEFERRED`, so a list that swaps names or positions can be rewritten row by row. Domain: `SavingsPlan` (list check, allocation), `Isin` (format + Luhn check digit), `CompoundInterest`, `SavingsRate`; `SavingsPlanService`, jOOQ adapter, `SavingsPlanController`. `PUT /savings-plan` updates ETFs with an `id`, creates those without and deletes the missing ones, so ids stay stable (WP-49 can reference them).
  - **API:** `GET/PUT /savings-plan`, `GET /savings-plan/allocation`, `GET /savings-plan/compound` in `api/openapi.yaml` (tag `savings-plan`). Input errors are `400 VALIDATION` with one `errors[]` entry (`etfs`, `etfs[2].isin`, `rate`, …) and the German message; the field rules live in the domain, not as bean constraints, so every message is German. The GET also returns the orders behind the rate default (`savingsRateSources`) for the "400,00 € + 100,00 €" hint.
  - **Decisions:** an order counts for the rate default when it isn't ended today (same rule as the overview's recommendations), so an order starting later already counts with its first amount. Start capital default is clamped at 0. The monthly rate is computed as `expm1(log1p(r)/12)` instead of `Math.pow(1 + r, 1/12) − 1`: the same value, without losing digits to the subtraction; still converted with 16 significant digits, the loop runs in `BigDecimal` with 34 digits, rounded half-up to cents once per shown value. Yearly values include year 0 (the start capital).
  - **Page "Sparplan"** (`/sparplan`): sidebar entry after "Daueraufträge" (there is no "Prognose" entry yet; move it below "Prognose" once that exists), on the phone in "Mehr" in the shared group "Planung" (Daueraufträge, Sparplan, Wunschliste). Rate, start capital, return and compared rates live in the URL (`?sparrate=…&start=…&rendite=…&raten=…`, cents and ‰); a value equal to its default is removed from the URL. Edit mode edits name, ISIN, status, %, note, order and removal for the whole list; server field errors show at the field. Comparison: table on wide screens, one group per horizon on the phone; line chart with stacked "Eingezahlt"/"Ertrag" areas for the first rate.
  - **Tests:** backend unit tests (list rules, ISIN, allocation incl. jqwik property for euros and 0 %, compound interest against hand values, the screen design's 42.441,50 € and the closed formula as a jqwik property, savings rate default) and `SavingsPlanApiIT`; 11 frontend tests (model, page incl. URL state, chips, edit/save, empty state, phone and desktop layout).
  - **Verified:** `./mvnw verify` green (incl. `npm run check`, `npm run build`, Vitest, ArchUnit/Modulith). End to end in headless Chromium against a throwaway PostgreSQL with fictional data: 1366px light and dark (allocation 350/88/62/0 €, comparison for three rates, edit mode with a server-side ISIN error), 390px light and dark (list, groups per horizon, edit mode), no horizontal scroll, no console errors besides the intended 400 of the invalid ISIN.
