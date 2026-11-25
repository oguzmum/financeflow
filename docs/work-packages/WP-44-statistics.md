# WP-44: Dynamic statistics

|                |                                                                                                       |
| -------------- | ----------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                     |
| **Status**     | done                                                                                                  |
| **Depends on** | [WP-25](WP-25-reporting-queries.md), [WP-28](WP-28-frontend-shell.md), [WP-31](WP-31-frontend-income-expenses.md) |

## Goal

Answer the questions the year matrix (FR-IE-1/2) can't answer at a glance (FR-IE-6): Where did I spend more or less than last year? How does one category develop over the years? What share of my spending goes where? What do I spend per month on average, and how much of my income do I keep? One page "Statistik", **calculated from the bookings**, nothing stored. Backend and UI in one package.

## Definition of done

- [x] **Base rules** (same as the matrix, so every number here can be found there): only `income` and `expense` bookings count, transfers and corrections never (FR-IE-5); private and business never mixed, by the account's scope (FR-ACC-5, default private); categories by their **current** tree (renamed categories keep their history, ADR-0004), archived ones appear where they have bookings; a main category's own bookings form the "(ohne Unterkategorie)" row (ADR-0004 rule 13). Bookings dated after today (`Europe/Berlin`, injected `Clock`) don't count
- [x] **Calculation** (module `reporting`, CQRS-lite like WP-25: jOOQ on the ledger's tables straight into view models, read-only, nothing stored). The filter (kind, scope, period, category) is **shared** with the WP-25 matrix and drill-down (`base(...)`), not copied, so a number here and the matching matrix cell can't drift apart
- [x] **Year comparison** for the chosen year Y against Y−1, per kind (Ausgaben / Einnahmen):
  - Per main category (expandable to its subcategories): sum Y, sum Y−1, Δ € and Δ % (Δ % empty if Y−1 is 0, tag "neu"); expenses also per cost type (fixed / variable) and the total. Sorted by the largest absolute Δ, the total row last
  - **Current year vs. the full previous year**: if Y is the current year, Y counts up to today and Y−1 the whole year; a hint above the table says so ("2026 bis 18.11. gegen 2025 komplett"). No year-to-date cut, no extrapolation
  - Chart: monthly totals of Y and Y−1 as two lines in one chart (Y solid, Y−1 dashed); months of Y after the current month are left out
- [x] **Shares:** share of each main category in the total of Y, per kind, in percent of the cents (one decimal, not forced to add up to exactly 100,0 %). Horizontal bars, largest first; the categories below 2 % are folded into one "Übrige (n)" bar that expands; expenses also the fixed/variable split
- [x] **Averages & savings rate:**
  - Ø per month in Y for income, expenses, fixed, variable = sum ÷ number of months. A **past year** divides by 12 (or by its months from the first booking of the scope, for the first year). The **current year** divides by its full months only and leaves the running month out of the Ø (hint "Ø aus 10 vollen Monaten"), while the sums still include it
  - Savings rate per year = (income − expenses) ÷ income, as a row per year with data (newest first): income, expenses, result, rate; current year marked "laufend". Business scope: same figures, label "Ergebnisquote" instead of "Sparquote". Income 0 → rate "–"
  - Key figures on top of the page: Ø expenses/month, Ø income/month, savings rate of Y, each with the change against Y−1
- [x] **Trend per category:** pick a main or subcategory (or "Alle Ausgaben" / "Alle Einnahmen") and a range 12 Monate / 5 Jahre / Alles (default 5 Jahre): monthly sums as bars plus the **moving 12-month average** as a line (needs 12 months of history; earlier months show no line point). Shortening the range only cuts the output, the moving average still uses the earlier months. Summary: Ø per month in the range, highest and lowest month (with month), year sums of the last years in the range
- [x] **Drill-down:** every amount that stands for a (category, period) — a comparison cell, a share bar, a trend month — opens the drill-down from WP-31 (same panel / bottom sheet, same booking edit). Drill-down sum = shown value (FR-IE-4)
- [x] **API** (+ `api/openapi.yaml`):
  - `GET /statistics/year?kind={expense|income}&scope={private|business}&year={yyyy}` → key figures (Ø per month incl. the month basis, savings rate, changes vs. Y−1), comparison rows (main + sub, cost types, total: sum Y, sum Y−1, Δ, Δ %), monthly totals of Y and Y−1, shares, `current` flag and cut-off date
  - `GET /statistics/trend?kind&scope&category={id}|all&range={12m|5y|all}` → one row per month (sum, moving 12-month Ø or null), summary, year sums
  - `GET /statistics/savings-rate?scope` → one row per year (income, expenses, result, rate, `current` flag)
  - 400 for an unknown or wrong-kind category, an invalid range or a year without data; the year picker reuses `/reports/years` (FR-IE-3)
- [x] **Page "Statistik"** (`/statistik`, own sidebar entry below "Auswertung"; on the phone via "Mehr"):
  - Header: scope switch Privat / Geschäftlich, kind switch Ausgaben / Einnahmen, year select (every year with data; default current year). Scope and year live in the URL and follow the remembered choice of the WP-31 pages
  - Order: key figures → year comparison (chart + table) → shares → trend → savings rate per year
  - Increases of expenses in the expense color, decreases in the income color (and the other way round for income), always with sign; color is never the only cue
  - Empty state: no bookings in the scope → hint with links to capture and migration (as the overview); Y−1 without data → comparison columns "–" and the hint "kein Vorjahr"
  - Phone: sections stacked, comparison as a list (category, Y, Δ) with the main categories folding, charts at full width, no horizontal page scroll
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-44: Statistik Ausgaben 2026 (Desktop)", "WP-44: Statistik (Handy)"
- [x] **Tests:** backend: hand-computed two years (comparison Δ and Δ %, new category without previous year, archived and renamed category, "(ohne Unterkategorie)", transfers and corrections excluded, scopes not mixed), current year vs. full previous year and Ø over full months only, first year divided by its own months, moving average with less than 12 months, range cut keeps the moving average, future-dated booking excluded; invariants on the WP-25 random dataset: **comparison totals = WP-25 year totals**, sum of the shares = total, every trend month = the matching matrix month total, every drill-down sum = its shown value; frontend: switches and URL, sorting by Δ, fold "Übrige", drill-down request parameters, empty states, phone list
- [x] Performance: on the WP-25 benchmark dataset (150k bookings, 16 years) every endpoint (trend "Alles" for "Alle Ausgaben" included) stays below the QA-9 target; plan noted in the log
- [ ] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Free date ranges, comparing arbitrary years (only Y vs. Y−1) or months against each other
- Forecasts, extrapolating the running year, seasonal analysis
- Budgets / targets per category
- Statistics on accounts or wealth (that's WP-43 Kontostände and WP-41 Prognose); transfers into the brokerage are not "saving" here, the savings rate is income − expenses only
- Tags (FR-TX-5), statistics per payee or note text
- Export of the statistics (the full export WP-38 has the bookings)

## Learning goals & concepts

- Year-over-year comparison in one query (`FILTER (WHERE …)` aggregates or a self-join on the month)
- Moving averages with window frames (`AVG … OVER (ORDER BY month ROWS BETWEEN 11 PRECEDING AND CURRENT ROW)`) and why the frame must see the months before the cut
- Keeping one filter rule shared across several read models; invariants between them (the parts add up to the matrix)
- Honest averages: which denominator, and saying it in the UI

## Reading

- [ADR-0002](../adr/0002-transfers-and-corrections.md) (what counts as income/expense), [ADR-0004](../adr/0004-categories.md) (renaming, archiving, "(ohne Unterkategorie)")
- [WP-25](WP-25-reporting-queries.md) log (shared filter, benchmark setup), [WP-31](WP-31-frontend-income-expenses.md) log (drill-down, year/scope in the URL)
- PostgreSQL docs: Window Functions (frame clause), aggregate `FILTER`

## Log

- 2026-11-18: decisions
  - **Own page "Statistik"** with its own sidebar entry, not a tab under "Auswertung" and not cards on the overview.
  - **All four parts of FR-IE-6:** year comparison, trend per category, shares, averages & savings rate.
  - **Current year against the full previous year**, no year-to-date cut and no extrapolation; the page says so above the comparison.
  - **Main categories, expandable to subcategories**; the trend picker offers both levels.
  - Also settled: Ø per month of the current year only over full months (the running month would pull it down); moving average over 12 months; small shares below 2 % folded; every amount opens the WP-31 drill-down. Computed on every request, nothing stored, module `reporting` like WP-25. No new ADR: ADR-0002, ADR-0004 and ADR-0005 (CQRS-lite) already decide it.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (expenses 2026 against 2025 on desktop, the same page stacked on the phone) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: built
  - Backend: `StatisticsReport` in `reporting` (jOOQ, read-only, nothing stored) with `GET /statistics/year`, `/statistics/trend` and `/statistics/savings-rate`; 400 (`VALIDATION`) for an unknown or wrong-kind category, an invalid range and a year without bookings. The WP-25 filter moved into `ReportFilter.base(...)` and is used by matrix, drill-down and statistics alike. "Today" is `Europe/Berlin` from the injected `Clock`; later bookings never count.
  - Drill-down cut-off: the matrix is unchanged, but the statistics stop at today. `GET /reports/{kind}/{year}/bookings` got an optional `until` parameter so the drill-down of a running-year amount sums to exactly the shown value; the panel then says "bis dd.mm.yyyy".
  - Decisions on details: a year is valid when it has any income/expense booking (same as the year picker); "kein Vorjahr" when Y−1 has nothing up to today; the first year's month basis and the trend series start at the scope's first booking; the comparison lists only categories with bookings in Y or Y−1; shares are 0 % when the total is ≤ 0; the trend's moving average is empty for the running month and the summary (Ø, highest, lowest) uses full months only; year sums cover the years starting inside the range. Key figures always show expenses, income and the rate, plus a fourth tile with the sum of the chosen kind. The kind lives in the URL as `?art=ausgaben|einnahmen`; the statistics queries hang under the reports query key, so a booking change refreshes them.
  - Plan: comparison is one pass with `SUM … FILTER` per year and `ROLLUP` over (main, category); the trend joins `generate_series` months to the sums and takes `AVG … OVER (ORDER BY month ROWS 11 PRECEDING)`, cutting the range only in the outer query so the average still sees earlier months; sums are limited to the window start. Benchmark (150k bookings, 16 years, p50/p95): year (current, expenses) 63/68 ms, year (2025, income) 45/56 ms, trend "Alle Ausgaben" Alles 112/132 ms, trend main 5 Jahre 39/43 ms, savings rate 58/70 ms, all below QA-9; `EXPLAIN ANALYZE`: comparison ~30 ms, trend Alles ~67 ms (seq scan + hash joins, WindowAgg over 191 months).
  - Verified: `./mvnw verify` green (incl. `npm run check`), `npm run build`; backend tests hand-computed plus invariants on random data (comparison totals = matrix year totals, shares sum = total, trend month = matrix month, drill-down sum = shown value); 191 frontend tests. Still open: the end-to-end pass in headless Chromium (1366px light/dark, 390px).
