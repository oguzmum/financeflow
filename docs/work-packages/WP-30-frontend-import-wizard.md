# WP-30: Frontend: import wizard

|                |                                                                   |
| -------------- | ----------------------------------------------------------------- |
| **Owner**      | `claude`                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                 |
| **Status**     | done                                                              |
| **Depends on** | [WP-28](WP-28-frontend-shell.md), [WP-24](WP-24-import-commit.md) |

## Goal

UI for the import flow from WP-16/WP-18.

## Definition of done

- [x] Upload, mapping of unknown categories, preview with classification, commit, result. ~~Import history with undo~~: dropped, see log (ADR-0008)
- [x] Handles large files and error rows gracefully

## Log

- 2026-11-17: Built after the four migration screens of the design (`Migration-1` to `-4`), on `/migration`.
  - **Steps follow the server's batch** ([state-import-batch.md](../diagrams/state-import-batch.md)): none or discarded → 1 files, blocked → 2 mapping, ready → 3 preview, committing/committed/failed → 4 result. The page loads `GET /import/batches/current`, so a reload lands on the same step.
  - **Mapping** is not edited in the app (ADR-0008: the migration file is the only place for mappings, the app never changes it). Step 2 shows the server's paste-ready YAML with "Snippet kopieren" (plain HTTP on the LAN has no clipboard API: then a note to copy by hand; the snippet is selectable as a whole), the affected names, and all other problems with type label and CSV line. Then upload both files again.
  - **No import history and no undo in the app**, against the original DoD: ADR-0008 keeps a batch in memory only and makes "reset" a script before the cutover, explicitly without a button. After the cutover the empty-ledger guard blocks every import anyway, so there is nothing to list or undo. Lineage per CSV line stays in `import_source_row`.
  - **Preview:** the count equation (S-2.1) with "jede Zeile der Datei ist erklärt", balances per account incl. closed ones (S-2.2), the confirm button names the number of bookings (a transfer = 1 booking, 2 lines).
  - **Large files and error rows:** client-side check (both files there, not empty, ≤ 20 MB, the server's multipart limit) before uploading; Spring's own 413 gets a German message; buttons are disabled while the dry run or commit runs, with a note that it takes seconds; more than 50 other problems are cut with "Alle N anzeigen" (a broken export has one problem per line).
  - **Backend fix on the way:** a failed commit could neither be retried (409, and the plan was dropped) nor discarded, against the state diagram and the contract. Now a failed batch keeps its plan, can be committed again, discarded, and expires like the others. 2 new ITs.
  - **Tests:** 7 unit tests (`model.test.ts`), 9 UI tests (upload as multipart, file checks, 413, non-empty ledger, long problem list, reload into the preview + commit, retry after failure, discard, expired). In headless Chromium against the real backend with the fictional fixtures (`docs/import/fixtures`): one mapping removed → blocked with snippet, reload stays there, corrected files → ready "28 Buchungen importieren", commit → result, accounts page shows the migrated accounts. Desktop and phone screenshots checked.
  - The jsdom/Node `File` mismatch makes the multipart body unreadable in Vitest; the unit test checks both fields are sent, the browser run checks the contents arrive.
  - Problem messages come from the backend in English (`account 'X' isn't mapped`); the type labels around them are German. Fine for a one-time tool used by me; not translated.
