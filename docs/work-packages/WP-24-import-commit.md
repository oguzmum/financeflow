# WP-24: Import: staging, dedup & commit

|                |                                                                                                            |
| -------------- | ---------------------------------------------------------------------------------------------------------- |
| **Owner**      | `me`                                                                                                       |
| **Phase**      | 6 · Build: core logic                                                                                      |
| **Status**     | done                                                                                                       |
| **Depends on** | [WP-16](WP-16-import-pipeline-design.md), [WP-22](WP-22-csv-parser.md), [WP-23](WP-23-category-mapping.md) |

## Goal

The heart of FR-IMP-3/4/5: preview classification and an idempotent, atomic commit.

## Definition of done

- [x] Preview classifies each row: new / duplicate / unmapped / invalid (read against ADR-0008: booked / ignored / problem, no "duplicate", see log)
- [x] Commit is atomic; importing the same file twice yields 0 new rows (test)
- [x] Edge cases from WP-02 covered by tests: two identical coffees on one day are **both** imported (no accidental de-duplication), transfer pairs become one transfer, balance corrections stay corrections
- [x] Undo of an import batch works (read against ADR-0008 §6: reset script, deferred to the WP-33 runbook, see log)
- [x] Transfers created according to WP-05
- [x] Reviewed by Claude

## Learning goals & concepts

- Transactions & isolation levels in practice
- Testing idempotency
- Race conditions: what if I double-click "commit"?

## Log

- 2026-11-15:
  - **DoD read against ADR-0008:** the migration runs once into an empty ledger, so there is no "duplicate" class and no dedup: every line is booked, explicitly ignored (with reason), or a problem that blocks Confirm. "Same file twice → 0 new rows" is the *ledger is empty* guard: a second import is blocked as a whole (`LEDGER_NOT_EMPTY`). "Undo" is the reset script of ADR-0008 §6 (drop DB, migrate, import again), part of the WP-33 runbook, not a batch-undo feature.
  - **Planner** (`MigrationPlanner`, pure, steps 4-8 of ADR-0008 §2): ignore list first (also matches invalid lines), unused ignore entries are problems; classify (`Modified Bal.` in all forms → correction, increase for `Income`/`Income Balance`); pair transfer halves by (time, mirrored accounts, amount) in file order, an unpaired half or a transfer that maps both sides onto one account is a problem, the other half is never invented; map via `SourceMapping`. Collects *all* problems; checks the coverage invariant `dataLines = income + expenses + 2 × transfers + corrections + ignored`.
  - **Runner** (`MigrationRunner`): lock (`pg_advisory_xact_lock`) → guard → accounts (parents first) → category tree → bookings through `BookingService.create` (ledger rules apply, savepoint per booking so every violation is listed) with lineage in `import_source_row` → ignored lines with reason → archive categories → close historical accounts (`AccountService.close`: balance 0, nothing after the date) → lineage count = data lines. Dry run and commit run the same code; the dry run's transaction is always rolled back, so the preview (counts, balance per account, balance at closing date) is exactly what Confirm writes.
  - **Archived categories:** the ledger rejects new bookings on archived categories (C7), so the tree is created unarchived and archived after the bookings. New in ledger: `CategoryService.archive`, plus `AccountService` (create, close incl. open sub-accounts) and `LedgerStatus.isEmpty`.
  - **Batches** (`MigrationService`): one in-memory batch, `BLOCKED`/`READY` → `COMMITTING` → `COMMITTED`/`FAILED`, or `DISCARDED` (also after 1 h without Confirm). Double-click on Confirm: only a `READY` batch starts a commit, a second call returns the batch as is; across processes the advisory lock plus the guard stop a second run. If the ledger changed between analysis and Confirm, the commit fails and writes nothing (test).
  - Modulith: the generated jOOQ table packages got their own `package-info` in the `schema` named interface (`propagate` didn't cover them), so `migration` can write its lineage table.
  - Tests: `MigrationPlannerTest` (12), `MigrationServiceIT` (13: dry run writes nothing, commit with lineage for every line, archived categories keep history, ignored lines with reason, Confirm twice, second import blocked, ledger changed → nothing written, closed account not at 0 → blocked, discard, expiry). The CSV fixture's closed account doesn't end at 0, so the happy path adds one balancing line.
  - **Real export:** `RealMigrationDryRunIT` (local only, `MM_EXPORT` + `MM_MIGRATION_FILE`, throwaway PostgreSQL) prints counts only and writes balances to `docs/private/migration-preview.txt`. Result: `READY`, 0 problems, 2,583 lines = 438 income + 1,538 expenses + 2 × 283 transfers + 41 corrections + 0 ignored; 15 accounts, the 4 historical ones closed at 0. Comparing the balances with Money Manager (S-2.2) is still to do by hand.
