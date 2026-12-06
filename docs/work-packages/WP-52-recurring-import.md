# WP-52: Recurring Money Manager import

|                |                                                                                       |
| -------------- | ------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                     |
| **Status**     | done                                                                                  |
| **Depends on** | [WP-24](WP-24-import-commit.md), [WP-30](WP-30-frontend-import-wizard.md)             |

## Goal

Money Manager stays the source. FinanceFlow imports the **full history once** and afterwards **one month at a time**,
without duplicates and without losing rows. The existing wizard (upload, preview, problems, confirm) is reused. Plan
and decisions: [PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md) (Q11–Q17, F1, F4, F7). Design:
[ADR-0013](../adr/0013-recurring-import.md).

## Definition of done

- [x] [ADR-0013](../adr/0013-recurring-import.md) "Recurring import" (supersedes ADR-0008 §3.1, §5, §6, §8); FR-IMP-\* and QA-2 rewritten, S-2.4 added
- [x] ADR-0013 accepted by me
- [x] Schema `V15`: `import_run`; `import_source_row` with `import_run_id` + `row_date`; mapping tables for accounts, categories, ignore lines
- [x] Period from the file name, rows inside the period, whole months, running month "unvollständig"
- [x] Gap rule and "the incomplete month must be imported again"
- [x] Replace: all bookings in the period are deleted; preview splits imported / not imported and lists the latter
- [x] Rows on a closed account, or a period with bookings on a closed account → problem
- [x] First import on an empty ledger as before (CSV + YAML), and its mappings/ignore list end up in the database
- [x] Later imports: CSV only; unmapped names are mapped in the wizard (existing account or new account; existing category); written only with the commit
- [x] Wizard: "Import" instead of "Migration", period with "unvollständig", previous imports, mapping form, replace summary
- [x] Tests: two consecutive months; same month twice; overlap; gap; transfer pair; balance corrections; new category; new account; row on a closed account; full rollback on any failure
- [x] Verified end to end with fictional data: full history, then two single months, balances = Money Manager

## Decisions

| # | Question | Decision |
| --- | --- | --- |
| Q11 | Same month again | Replace |
| Q12 | Gap | Block, naming the missing months |
| Q13 | Mappings | In the database after the first import; new ones in the wizard |
| Q15/F4 | Running month | May be imported, marked "unvollständig"; the next import must start with it |
| Q16 | New accounts | The wizard may create them |
| Q17 | Name | "Import" in the UI |
| F7 | What a replace deletes | All bookings in the period, listing the not-imported ones |
| — (mine) | Period | From the file name `CASHBOOK_<from>~<to>.csv`; rows outside are problems |
| — (mine) | New categories | Not in the wizard; create on the Kategorien page, then map |
| — (mine) | Closed accounts | Rows on them, or bookings on them in the period, block |

## Out of scope

- Fetching the export automatically (Money Manager has no API), fuzzy duplicate detection.
- Creating categories in the wizard; editing stored mappings outside an import.

## Log

- 2026-12-06: Implemented.
  - **Schema `V15`:** `import_run` (period, unvollständig, counts, replaced); `import_source_row` keyed by `(import_run_id, line_no)` plus `row_date`; `import_account_mapping`, `import_category_mapping` (ids, cascade on delete), `import_ignore_rule`. Existing lineage becomes one import "Migration (vor WP-52)" (tested on a throwaway DB with legacy rows).
  - **Domain:** `ImportPeriod` (file name, shape rules, unvollständig), `ImportCoverage` (gap rule + incomplete month), planner checks rows against the period. `SourceMapping` now maps onto names from the file *or* from the database.
  - **Runner:** first import as before, plus import record, mappings and ignore list stored. Later import under the advisory lock: gap rule, new accounts from the wizard, closed-account check (rows on one, or bookings on one in the period), delete every booking in the period through `BookingService.delete`, book, store chosen mappings. Preview lists the replaced bookings, the not-imported ones by name (F7).
  - **Service/API:** `POST /import/batches` (migration file optional, the file name carries the period), `POST /import/batches/{id}/mappings` (same batch, analyzed again, nothing written), `GET /import/runs`. Problem types `period`, `gap`, `out_of_period`, `closed_account`. New problem texts in German.
  - **Wizard:** "Import" in the UI (`/import`, `/migration` redirects). First step asks for the YAML only on the empty database, shows "Bisherige Importe" and where the next export starts. Mapping form (existing account, new account with name/kind/scope, existing active category of the right kind). Preview: period with "unvollständig", "Wird ersetzt" with the not-imported bookings, chosen mappings, new accounts tagged. "Weiteren Export importieren" after a commit.
  - **Tests:** `RecurringImportIT` (14: consecutive months, same month twice, overlapping range, gap, no period / rows outside, running month, YAML on a later import, new combination, wrong-kind/archived category, new account, captured booking replaced, row on a closed account, period with a closed account, failed commit writes nothing), `ImportPeriodTest`, `ImportApiIT` (+2), wizard tests (+4), schema I1–I4 adjusted. `./mvnw verify` green (612 tests), `npm run check` green.
  - **End to end** (jar against a throwaway Postgres, fictional data): first import (February fixture) confirmed in the browser; March with a new account "Kreditkarte" → "Visa" and "Bio-Laden" → Supermarkt chosen in the wizard, balances checked by hand; April twice (second replaced 2, balances equal, first April run shown as "ersetzt"); June after April blocked with "Mai 2025 fehlt".
  - **Not done / limits:** new categories can't be created in the wizard (by design); stored mappings can't be edited outside an import; a category merge drops the merged category's mappings (the next import asks again). The real export (`RealMigrationDryRunIT`) wasn't run here.
- 2026-12-06: ADR-0013 accepted.
