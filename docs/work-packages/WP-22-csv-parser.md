# WP-22: Money Manager CSV parser (adapter)

|                |                                                                                                              |
| -------------- | ------------------------------------------------------------------------------------------------------------ |
| **Owner**      | `me`                                                                                                         |
| **Phase**      | 6 · Build: core logic                                                                                        |
| **Status**     | done                                                                                                         |
| **Depends on** | [WP-02](WP-02-profile-csv-export.md), [WP-16](WP-16-import-pipeline-design.md), [WP-21](WP-21-money-type.md) |

## Goal

Parse the export into source-independent import records. This is the first _adapter_ behind the import port.

## Definition of done

- [x] Parser turns the fixture file from WP-02 into typed records; invalid rows become reported errors, not exceptions that abort everything
- [x] Normalization rules applied (whitespace, encoding, dates) as described in `docs/import/money-manager-csv.md`
- [x] Full real export parses without errors (run locally, not in CI)
- [x] Reviewed by Claude

## Learning goals & concepts

- Adapter in hexagonal architecture
- Parse, don't validate
- Error accumulation vs. fail-fast

## Reading

- Alexis King: "Parse, don't validate"

## Log

- 2026-11-15:
  - **Port** `SourceReader` in `migration.domain` (ADR-0008 §8): `read(byte[]) → SourceReadResult(rows, problems, dataLines)`. Never throws for bad content.
  - **Records:** `SourceRow(lineNo, raw, SourceRecord)`; `SourceRecord` is fully typed (`LocalDateTime` period, `Money` amount, `SourceType` enum) but still in Money Manager's terms (names, row types). `lineNo` is the physical line (header = 1), as stored in `import_source_row.line_no`; `raw` is the exact line for lineage and `ignore`.
  - **Parse, don't validate:** a line becomes either a typed record or a `SourceProblem` with *all* its defects (error accumulation inside a line and across the file); nothing downstream re-checks the format. Unknown row types are rejected here already (moved from ADR-0008 step 4 into step 3: the enum is the parse result). Classifying `Modified Bal.` rows stays in step 4 (WP-24).
  - **Line rules:** exactly 12 fields (E4), strict `dd.MM.yyyy, HH:mm:ss`, `Accounts`/`Category` required, `Currency = EUR`, `Tag` must be empty (tags aren't migrated, so a set tag would be lost silently), `EUR`/`Amount`/`Accounts`(2nd) parsed with `MoneyFormat.parseCsvAmount` and equal after rounding.
  - **File rules** (whole-file problems, no rows): strict UTF-8 (invalid bytes are an error, not U+FFFD), no BOM, CRLF, exact header. A final line break is tolerated.
  - **Normalization:** text fields trimmed and NFC-normalized (macOS may produce NFD, e.g. in the YAML mapping file); empty optional fields → `null`. Added to the CSV spec §2.
  - Tests: `MoneyManagerCsvReaderTest` (32): fixture (all 30 lines, counts per type, float artifacts, emoji, after midnight, two coffees, raw lines), every invalid-line case, whole-file cases.
  - **Real export** (`RealExportCheckTest`, local only via `MM_EXPORT`, prints counts and reasons only): full history 2,583 data lines → 2,583 parsed, 0 problems; October export 60 → 60, 0 problems.
