# WP-54: All-time figures

|                |                                                                                                                          |
| -------------- | ------------------------------------------------------------------------------------------------------------------------ |
| **Owner**      | `claude`                                                                                                                 |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                        |
| **Status**     | in progress                                                                                                              |
| **Depends on** | [WP-25](WP-25-reporting-queries.md), [WP-31](WP-31-frontend-income-expenses.md), [WP-44](WP-44-statistics.md)            |

## Goal

Besides one year, the overview, the expenses/income matrix and the statistics show **the whole period** (first year with
data until today) or **a range of whole years** (from–to). Plan and decisions:
[PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md) (Q22–Q25, F5, F6).

## Definition of done

- [x] **Base rules** as WP-25/WP-44: only `income`/`expense`, transfers and corrections never, scopes never mixed,
      current category tree, archived categories only where they have bookings, "(ohne Unterkategorie)" row. Bookings
      after today (`Europe/Berlin`) don't count. The planned wishlist line (WP-48) is never part of a period
- [x] **Period selection** on all three pages: the year select offers "Gesamt", "Zeitraum…" and every year with data.
      "Gesamt" = first year with data until the current year; "Zeitraum…" shows two selects von/bis (whole years, F6).
      URL `?zeitraum=gesamt` or `?von=2020&bis=2024`, else `?jahr=`; remembered like the year (WP-31)
- [x] **API** (+ `api/openapi.yaml`):
  - `GET /reports/{kind}/period?scope&from&to` → category tree like the year matrix with **one column per year** and
    the period sum, cost-type subtotals, totals, `cutoff`
  - `GET /reports/{kind}/period/bookings?scope&from&to[&year][&costType|mainCategoryId|categoryId]` → drill-down,
    sum = shown value
  - `GET /statistics/period?scope&from&to` → sums and Ø per month (full months only, the running month left out),
    Ø per year (= Ø per month × 12), month basis, savings rate over the period, one row per year (income, expenses,
    result, rate, `current`), shares of both kinds
  - 400 for `from > to` or a range beyond 100 years
- [x] **Übersicht** with a period: cards income / expenses / result over the period with Ø per year and Ø per month;
      bars per **year**; table per year with the sum row; accounts card unchanged; fixed/variable over the period
- [x] **Matrix** with a period: rows = categories as today, **one sum column** (Q23); drill-down per (category,
      period); phone: list with the sums, main categories folding
- [x] **Statistik** with a period: key figures (Ø expenses/month, Ø income/month, savings rate, sum of the kind) over
      the full months; **years compared per category** (rows = categories, columns = years + Σ, F5) with drill-down per
      (category, year) and (category, period); shares over the period; trend as before; year totals (income,
      expenses, result, rate) plus a row over the whole period
- [x] **Invariants** (tests): period totals = sum of the year columns; each year column = the WP-25 year total cut at
      today; drill-down sums = shown values; shares sum = total
- [x] Performance: the period endpoints on the WP-25 benchmark dataset (150k bookings, 16 years) below QA-9
- [x] Verified: backend and frontend tests, `npm run check`, `npm run build`, end to end against a throwaway database
- [ ] Checked by me in the browser

## Decisions

| # | Question | Decision |
| --- | --- | --- |
| Q22 | Which pages | Overview, matrix, statistics |
| Q23 | Matrix "Gesamt" | One sum column per category |
| Q24 / F5 | Statistics "Gesamt" | Years compared per category, totals per year, income/expenses over all years |
| Q25 / F6 | Free period | Yes, in whole years (from–to) |
| 2026-12-06 | Layout | Draft (period in the year select, cards/bars/table per year, sum column, years × categories) approved |
| 2026-12-06 | Ø per year | Ø per month × 12, from the full months; the basis is shown |
| — (mine) | Future bookings, wishlist | Not in a period (cut at today; planned line only in the current year view) |

## Out of scope

- Periods in months, comparing arbitrary periods with each other, extrapolation.

## Log

- 2026-12-06: built
  - **Backend** (module `reporting`, CQRS-lite, nothing stored): `Period` (whole years, `from > to` or more than 100 years → `VALIDATION`), `IncomeExpenseReport.period(...)` with `ROLLUP(cost type, main, category), ROLLUP(year)` over the shared `ReportFilter.base`, cut at today, the tree and visibility rules of the year matrix; `periodCell(...)` for the drill-down (whole period or one `year`, same row filters as the year cell). `StatisticsReport.period(...)`: one pass grouped by year, kind and main category with `SUM … FILTER (WHERE date < first of the running month)` for the full months; Ø per month = full-month sum ÷ month basis (sum of the WP-44 month bases of the years), Ø per year = × 12; savings rate over the sums; shares of both kinds through the WP-44 share rules. Endpoints `GET /reports/{kind}/period`, `GET /reports/{kind}/period/bookings`, `GET /statistics/period` (+ `openapi.yaml`), requirement FR-IE-7.
  - **Frontend:** the year select of overview, matrix and statistics offers "Gesamt" and "Zeitraum …" (then von/bis); URL `?zeitraum=gesamt` / `?von=&bis=`, remembered like the year (`ff.reports.year` = `gesamt` or `2020-2024`). Overview: three cards with Ø per month and per year, bars per year (`YearChart`, the month chart generalised), table per year with the sum row, accounts and fixed/variable of the period. Matrix: one sum column, mains unfolded like the year matrix, drill-down of the whole period; phone: list. Statistics: key figures over the full months, "Jahre im Vergleich" (categories × years + Σ, mains folded, every amount drills into its year or the period), shares of the period, trend as before, savings rate per year with a row over the period. The planned wishlist line never shows in a period.
  - **Differs from WP-44 on purpose:** the WP-44 Ø of the running year divides the sum *including* the running month by the full months; a period divides only the full months' sum.
  - **Tests:** `StatisticsReportIT` hand-computed (columns per year, cut at today, archived only with bookings, drill-down per period/year/row/cost type, Ø over 32 full months without November, shares, a past range, business scope, invalid period/year) and invariants on the random dataset (each year column = the WP-25 year total and main subtotal, sums = sum of the columns, every main/row drill-down = its value, shares sum = total = period total, statistics year rows = matrix year totals); `StatisticsApiIT` (shape, 400s). Frontend: `period.test.tsx` (choice parsing/resolving, lines, overview, matrix and its drill-down request, switching year → Gesamt → range → year, statistics table and rate row).
  - Benchmark (150k bookings, 16 years, p50/p95): `period(EXPENSE, Gesamt)` 145/173 ms, `period(INCOME, 2020–2024)` 7/11 ms, `statistics.period(Gesamt)` 111/143 ms (first version with four scans was 282/684 ms, merged into one), drill-down of a main over Gesamt 68/75 ms; all below QA-9.
  - Verified: `./mvnw verify` green (325 integration tests, incl. `npm run check`), 392 frontend tests, `npm run build`. End to end with fictional data (2020–today) on a throwaway PostgreSQL: overview, matrix and statistics with "Gesamt" and 2021–2024, drill-down of Miete 2021–2024 = 48 bookings = shown sum; 390px without horizontal scroll, no console errors. Found and fixed there: the matrix kept its 1040px minimum width, so the single sum column stretched and its numbers ended up off screen (`.app-mx--period`).
