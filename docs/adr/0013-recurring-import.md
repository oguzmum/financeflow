# ADR-0013: Recurring Money Manager import

- **Status:** Accepted
- **Date:** 2026-12-06
- **Supersedes:** [ADR-0008](0008-migration-pipeline.md) §3.1 (empty-ledger guard), §5 (one batch, immutable), §6 (reset and re-run), §8 (module deleted after cutover)
- **Related:** FR-IMP-1 to FR-IMP-5, QA-2, S-2.1 to S-2.4, ADR-0002, ADR-0003, ADR-0004, ADR-0005, ADR-0008, [state-import-batch](../diagrams/state-import-batch.md), [seq-csv-import](../diagrams/seq-csv-import.md), [PLAN-2026-12](../work-packages/PLAN-2026-12-mac-mini-and-monthly-import.md) (Q11–Q17, F1, F4, F7), WP-52

## Context

ADR-0008 built a **one-time** migration: one import into an empty ledger, then FinanceFlow is the source and the module
is deleted. PLAN-2026-12 turns this around: **Money Manager stays the place where I capture bookings**. FinanceFlow
gets the full history once and then **one month at a time** (Q11–Q17, F1, F4, F7):

- Same month again → **replace** it (Q11). Replacing deletes **all** bookings in the period, not only imported ones (F7).
- Gap → **block**, naming the missing months (Q12).
- Mappings live **in the database** after the first import; new names are mapped **in the wizard** (Q13). The wizard
  may **create new accounts** (Q16).
- Only complete months, except the running one, which is marked "unvollständig" and must be imported again by the
  next import (Q15, F4).
- The first import on the empty ledger stays as it is: CSV + private migration file (F1).

What stays from ADR-0008: the pipeline steps 2–8 (read, classify, pair, map, amounts, ignore), the dry run that runs
the real commit and rolls back, one transaction per commit, lineage per CSV line, the source port, the batch in memory.

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| What a later import replaces | **Every booking dated in the file's period** `[from, to]` (the file is the truth for its period) | Only bookings of the overlapping import records (leaves captured or generated bookings as duplicates, against F7); diff per row (Money Manager has no row ids, CSV spec Q-11) |
| Where the period comes from | **File name** `CASHBOOK_<from>~<to>.csv`, rows must lie inside | Min/max of the rows (a month without bookings at its end would shrink the period; a gap would go unnoticed) |
| Where mappings live after the first import | **Tables in the database**, keyed by the Money Manager names, pointing at account/category ids | Keep the YAML file (Q13 says no); store name paths (break on a rename in FinanceFlow) |
| When wizard mappings are written | **With the commit**, in the same transaction; until then they belong to the batch | Immediately (writes before confirm, against FR-IMP-4) |
| New categories from the wizard | **No**: map to an existing category; a new one is created on the Kategorien page first (Q21) | Create in the wizard (second category editor, more UI) |
| Rows on a closed account / replacing a period with bookings on a closed account | **Problem, blocks** | Re-open the account (one-way by ADR-0003); skip the rows (loses data) |

## Decision

### 1. Two kinds of import

| | First import | Later import |
|---|---|---|
| When | Ledger empty (no accounts, categories, bookings) | Ledger not empty |
| Inputs | CSV + migration file (ADR-0008 §1) | CSV only; a migration file is a problem ("only for the first import") |
| Creates | Accounts, category tree, bookings, closes historical accounts (as ADR-0008) | New accounts chosen in the wizard, bookings |
| Mappings | Taken from the file, **stored** at commit | Read from the database; new ones chosen in the wizard, stored at commit |
| Ignore list | From the file, stored at commit; an entry without a match is a problem | Stored entries apply when their line shows up again; no stale check |

### 2. Period

- Taken from the file name `CASHBOOK_<from>~<to>.csv` (dates `yyyy-MM-dd`). No such name → problem `period`.
- Every row must be dated inside `[from, to]` → otherwise problem `out_of_period` per line.
- `from` is the 1st of a month (any day if no earlier import starts before it, *amended 2026-12-31*: a full
  export starts on any day). `to` is the last day of a month, or a day in the
  **running** month. A month after the running one → problem.
- **Unvollständig:** the month of `to` hasn't ended on the import day (today ≤ last day of that month). Shown in the
  preview and stored with the import.

### 3. Gap and the incomplete month

The months covered by all import records, together with the new period, must form **one unbroken range**. Otherwise
problem `gap` naming every missing month. If the latest import (by `to`) is unvollständig and the new period goes
beyond that month, the new period must **start with it** (F4), otherwise problem `gap`.

### 4. Replace

Inside the commit transaction, before booking:

1. All bookings dated in `[from, to]` are deleted through ledger's public API (`BookingService.delete`, history kept).
   Lineage of deleted bookings goes with them (FK cascade); ignored lines of earlier imports in the period are deleted
   too (they carry their row date).
2. The preview shows how many bookings go, split into **imported** and **not imported** (captured, generated by a
   standing order); the not-imported ones are listed (F7).
3. *(Amended 2026-12-31.)* A closed account's history may be imported and replaced: rows up to its closing date are
   fine, also on archived categories. Problem `closed_account` if a row is dated after the closing date, or if a closed
   account isn't at 0 after the whole import (ADR-0003; checked once at the end, not per booking).

### 5. Import record and lineage

- `import_run`: id, file name, period, unvollständig, time, counts (data lines, income, expenses, transfers,
  corrections, ignored, replaced bookings). Written by the commit. The list "Bisherige Importe" reads it; an import
  whose bookings were replaced later shows as (partly) replaced, counted from its remaining lineage rows.
- `import_source_row` gets `import_run_id` and `row_date`; its key becomes `(import_run_id, line_no)`. The count check
  (S-2.1) is per import: lineage rows of this import = data lines of the file.

### 6. Mappings in the database

- `import_account_mapping (source_name → account_id)` and `import_category_mapping ((type, category, subcategory) →
  category_id)`, `import_ignore_rule (raw_line, reason)`. Owned by the `migration` module; ids, not name paths, so a
  rename in FinanceFlow keeps the mapping.
- A deleted account or category (only possible without bookings) takes its mappings along (cascade). A category
  merge (WP-45) deletes the source category, so its mappings go too: the next import asks again. Accepted, it is rare.
- *(Amended 2026-12-31.)* **Same name, no question:** an unmapped account name that equals a FinanceFlow account, or an
  unmapped combination that equals an active category of the same kind (main and subcategory, ignoring case), is mapped
  automatically. The preview lists it under "Neue Zuordnungen", the commit stores it. No partial matches.
- *(Amended 2026-12-31.)* `V21` derives missing mappings from the lineage of earlier imports. `V15` had left the tables
  empty for an installation migrated before it, so the first monthly import asked for every name.
- Wizard: an unmapped account name that matches nothing → map to an existing account or **create a new account** (name, kind, scope,
  optional parent). An unmapped combination → map to an existing active category of the matching kind. The choices
  are part of the batch: the server re-plans the kept CSV with them (dry run again) and writes them only with the
  commit.

### 7. Batch

Still one batch in memory, expiring after 1 h. It keeps the CSV bytes, so choosing mappings re-plans without a
re-upload. States unchanged ([state-import-batch.md](../diagrams/state-import-batch.md)), plus the transition
"mappings chosen" from `blocked`/`ready` back to `blocked`/`ready`.

### 8. Module

`migration` stays (no deletion after cutover, ADR-0008 §8 superseded). In the UI it is called **"Import"** (Q17). The
reset script stays as a tool for trial runs but is no longer the undo: a wrong month is fixed by importing it again.

## Consequences

- **Positive:**
  - One rule for every later import: the file replaces its period. Re-importing a month, a range or the running month
    is the same operation, idempotent, and can't create duplicates.
  - Nothing is written before Confirm, also not the wizard's mappings and new accounts.
  - The preview still runs the real commit (delete + book) and rolls back, so it can't disagree with the result.
- **Negative / accepted trade-offs:**
  - Bookings captured in FinanceFlow inside an imported period are deleted (F7). The preview lists them.
  - A period with activity on an account after it was closed in FinanceFlow can't be imported.
  - A file renamed by hand loses its period; the import blocks until the name is right.
  - Old ignore entries stay in the database forever (a handful of lines).
- **Follow-ups:**
  - WP-53: with capture switched off, replacing never deletes captured bookings.
  - Requirements FR-IMP-3/5 and QA-2, scenarios S-2.x rewritten (WP-52).
