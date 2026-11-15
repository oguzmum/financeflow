# WP-25: Reporting queries

|                |                                                                      |
| -------------- | -------------------------------------------------------------------- |
| **Owner**      | `me`                                                                 |
| **Phase**      | 6 · Build: core logic                                                |
| **Status**     | done                                                                 |
| **Depends on** | [WP-20](WP-20-schema-migrations.md), [WP-24](WP-24-import-commit.md) |

## Goal

Queries behind the income/expenses views (FR-IE-1…4).

## Definition of done

- [x] Month × category aggregates with main-category and fixed/variable subtotals, per year; transfers excluded; private and business separated (FR-ACC-5)
- [x] Drill-down query for one cell
- [x] `EXPLAIN ANALYZE` on a generated dataset of ≥ 15 years shows the QA-9 target is met; findings noted
- [x] Results reconcile with one hand-checked month from Excel
- [x] Reviewed by Claude

## Learning goals & concepts

- `GROUP BY ROLLUP / GROUPING SETS`
- Window functions
- Generating test data (`generate_series`)
- Reading query plans; when a materialized view would be justified (and its invalidation cost)

## Reading

- PostgreSQL docs: GROUPING SETS, CUBE, and ROLLUP
- _Use The Index, Luke_: aggregation chapter

## Log

- 2026-11-15:
  - **API** (`financeflow.reporting`, CQRS-lite per ADR-0005: jOOQ on ledger's tables straight into view models, no ledger domain objects): `IncomeExpenseReport.years(scope)` (FR-IE-3), `year(kind, scope, year)` → `YearReport` (FR-IE-1/2), `cell(Cell)` → `BookingLine`s (FR-IE-4). Only `income`/`expense` bookings count (FR-IE-5); private/business by the account's scope (FR-ACC-5, Q14).
  - **One aggregate query:** `GROUP BY ROLLUP(m.cost_type, m.id, c.id), ROLLUP(month)` yields rows, main subtotals, cost-type subtotals and the total, each per month and for the year, in one round trip; `GROUPING()` tells the levels apart (needed because `cost_type` is NULL for income). The main category is `coalesce(parent_id, id)`, so bookings on the main itself become the "(ohne Unterkategorie)" row (ADR-0004 rule 13). Pitfall found with real data: with no bookings at all, the grand-total grouping set `()` still returns one row with `SUM = NULL` (now skipped, test).
  - **Layout rules:** all active categories of the kind are shown, also empty (stable layout); archived ones only in years they were used (ADR-0004 rule 12). The "(ohne Unterkategorie)" row appears for mains without subcategories, otherwise only if used that year. Sort: German collation.
  - **Drill-down** shares the filter with the aggregate (`base(...)`), so a cell and its bookings can't drift apart. Tests: `IncomeExpenseReportIT` – a hand-computed year (subtotals, two identical coffees, transfers/corrections excluded, business separate, archived visibility, empty year, year picker) and random data (3 years, 3,900 bookings incl. transfers and corrections): **every cell of every view equals the sum of its drill-down** (> 1,000 cells), year total = all bookings of the year, subtotals = sums of their parts.
  - **Performance (S-9.1):** `ReportingBenchmarkIT` (local, `BENCHMARK=1`) seeds 150k bookings over 16 years (15 accounts, 108 categories) with `generate_series`, then 50 runs per query after warm-up; results and plans in `target/benchmark/reporting.txt`. On the MacBook (Testcontainers, PostgreSQL 18): year matrix p95 ≈ 20 ms (expenses) / 6 ms (income), drill-down year total p95 ≈ 14 ms, month cell ≈ 3 ms, year picker p95 ≈ 47 ms. Plan: bitmap index scan on `booking_kind_date_idx` (~7.6k rows per year) → hash joins → one `MixedAggregate` with all grouping sets in memory (665 kB). The year picker is a seq scan over all bookings (only 16 distinct years); still far below 300 ms, so no extra index. **No materialized view:** it would need invalidation on every booking write for a ~15× margin we already have. To repeat on the reference machine (C-8) during WP-32.
  - **Excel reconciliation:** `RealReportCheckIT` (local, `MM_EXPORT` + `MM_MIGRATION_FILE` + `REPORT_YEAR`) migrates the real export into a throwaway PostgreSQL and writes both views of the year to the git-ignored `docs/private/report-<year>.txt`. Compared one month of 2025 with Excel by hand: matches.
