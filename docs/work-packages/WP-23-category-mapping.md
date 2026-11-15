# WP-23: Category & account mapping logic

|                |                                                                           |
| -------------- | ------------------------------------------------------------------------- |
| **Owner**      | `me`                                                                      |
| **Phase**      | 6 · Build: core logic                                                     |
| **Status**     | done                                                                      |
| **Depends on** | [WP-07](WP-07-category-evolution.md), [WP-20](WP-20-schema-migrations.md) |

## Goal

Resolve source category labels and account names via the persisted mappings (FR-IMP-2).

## Definition of done

- [x] Mapping resolution: known → category; unknown → reported as unmapped
- [x] Saving a mapping makes it apply to all later imports
- [x] Rename a category: existing mappings and history stay correct (test)
- [x] Reviewed by Claude

## Log

- 2026-11-15:
  - **DoD read against ADR-0008:** mappings aren't stored in the DB any more but in the private migration file (YAML). "Saving a mapping" = adding it to the file; every run reads the file again, so it applies to every later import. "Rename" = renaming in the file's tree; mappings reference name paths, so a rename must be done in both places, and a forgotten mapping is caught by validation before anything is imported. After the import, renames in the app keep history anyway (bookings reference IDs).
  - **File format:** documented in `YamlMigrationFileReader` (javadoc) and shown in full by [`fixtures/migration-sample.yaml`](../import/fixtures/migration-sample.yaml), which maps every row of the CSV fixture. Changes against the ADR-0008 sketch: subcategories may be `{ name, archived }`; `ignore: []` allowed; strict keys (typos are errors).
  - **Port** `MigrationFileReader` → `MigrationFileResult` (file or *all* problems); adapter `YamlMigrationFileReader` (SnakeYAML `SafeConstructor`, so only plain maps and lists). Text trimmed + NFC like the CSV reader, except `ignore[].raw`, which must match the CSV line exactly.
  - **Validation** (`MigrationFileValidator`, pure): account names unique (case-insensitive), `source_names` unique across accounts, parent exists / is top-level / same scope, sub-account of a closed parent is closed; category names unique among siblings, no `/` in category names (it's the path separator), `cost_type` exactly on expense mains; mappings only for `Exp.`/`Income`, no duplicate keys, target kind matches (`Exp.` → `Ausgabe/…`), target exists in the tree; every `ignore` entry has a reason.
  - **Resolution** (`SourceMapping`): key = (type, category, subcategory); exact name match. `unmapped(rows)` collects unmapped account names (both sides of a transfer) and income/expense combinations; balance corrections (`Modified Bal.` in both forms, `SourceRecord.isBalanceCorrection()`) need no category. `Unmapped.toYaml()` = paste-ready snippets with `TODO`s that fail validation until filled in.
  - Tests: `YamlMigrationFileReaderTest` (26), `SourceMappingTest` (11, with both fixtures).
  - **Real export:** `MigrationDraftTest` (local only, `MM_EXPORT`, optional `MM_MIGRATION_FILE`) writes everything unmapped to `docs/private/migration-draft.yaml`, with row count and date range per entry as a comment. Without a migration file it's a complete starting file. Run against the full export: 2,583 rows → 15 accounts and 87 category combinations to map, 41 balance-correction rows need no mapping. The draft is valid YAML; the reader reports only the expected `TODO`s.
  - **Real migration file** written from the draft, the data profile's target tree (§4.2) and the mapping patterns (§4.4): all 2,583 rows map (0 unmapped). Decisions: expense tree as in the Excel tree, side-business and lending history as archived categories, new income tree; rows without a subcategory map to the main category only (ADR-0004 rule 13). Final balances computed from the export: two historical accounts aren't at 0 at their last row, so they're migrated **open** and closed later in the app (instead of a correction round trip through Money Manager, ADR-0008 §7). A target subcategory from the Excel tree contained `/` and was renamed; the validator caught it.
