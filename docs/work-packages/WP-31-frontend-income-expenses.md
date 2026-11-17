# WP-31: Frontend: income & expenses views (private + business)

|                |                                                                       |
| -------------- | --------------------------------------------------------------------- |
| **Owner**      | `claude`                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                     |
| **Status**     | done                                                                  |
| **Depends on** | [WP-28](WP-28-frontend-shell.md), [WP-25](WP-25-reporting-queries.md) |

## Goal

The MVP's main value: the views that replace the Excel sheets (FR-IE-1…4).

## Definition of done

- [x] Expense matrix (fixed/variable, main/sub, totals), income view, year switcher, drill-down
- [x] Business view for the small business (FR-ACC-6), kept apart from the private views
- [x] Usable on mobile (e.g. collapsed main categories, horizontal scroll only inside the table)
- [x] Monthly totals per view (part of FR-IE-1/2)

## Log

- 2026-11-17: Built.
  - **Overview** (`features/reports/OverviewPage.tsx`, route `/`): income, expenses and result of the year as cards, a bar chart per month (SVG with the WP-17 chart classes, tooltip per bar) and the month table with the year sum; beside it the open accounts of the scope with their balance and the fixed/variable split with a link to the matrix. Without any data an empty state points to capture and migration.
  - **Year and scope**: one year select (every year from `/reports/years`, FR-IE-3) and the private/business switch on all three pages. Both live in the URL (`?jahr=2025&bereich=geschaeftlich`) and the last choice is remembered per device, so moving between the pages keeps it. A year without data in the chosen scope falls back to the current year, else the newest year with data.
  - **Business view** (FR-ACC-6): the same pages with `bereich=geschaeftlich`; the overview then shows income, expenses and result per month and year of the business accounts only. No separate screen.
  - **Matrix** (`ReportPage.tsx`, `/ausgaben` and `/einnahmen`) from 900px: 12 months + year, expenses grouped fixed → variable → main → sub, income without a group row; mains fold (also "Alle zuklappen"), a main whose only row is "(ohne Unterkategorie)" has nothing to fold; archived categories carry a tag; the total row is the monthly total. Horizontal scroll stays inside the table box, the category column is sticky. Every non-empty cell (rows, mains, cost types, total, year column) is a button that opens the drill-down.
  - **Phones**: one month at a time per WP-18 (month/year switch, ‹ › between months, total with fixed/variable meter, mains with their subcategories folded in, only rows with a value), plus an Ausgaben/Einnahmen switch since both sit behind the "Auswertung" tab.
  - **Drill-down** (`Drilldown.tsx`): right-hand panel from 900px, bottom sheet below (new `side` variant of `Sheet`). Context line (period · scope · group), count, sum, the bookings by day; head and sum stay visible, the list scrolls. Tapping a booking opens the edit form from WP-37 in the panel; after saving or deleting, cell and matrix reload.
  - Deviation from WP-18: no "In Buchungen mit Filter öffnen" in the drill-down, because the booking list can't filter by month or carry filters in the URL. The mobile overview is the responsive desktop page (no "last 6 months" or "last bookings" card).
  - Logic in `features/reports/model.ts` (matrix lines, cell filters, month results, axis scale) with unit tests; UI tests for overview, scope switch, matrix, drill-down incl. request parameters, folding, year switch and the phone view. `npm run check` green, 169 frontend tests.
  - Verified end to end against a throwaway database with fictional data (two years, a business account): 1366px light and dark, 390px; cell value = drill-down sum, no horizontal page scroll on the phone, no console errors.
