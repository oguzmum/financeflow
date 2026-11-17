# WP-38: Full data export

|                |                                     |
| -------------- | ----------------------------------- |
| **Owner**      | `claude`                            |
| **Phase**      | 7 · Build: frontend, CRUD, deploy   |
| **Status**     | done                                |
| **Depends on** | [WP-27](WP-27-backend-crud-auth.md) |

## Goal

Export everything in an open format, so the data is never locked in (FR-X-4).

## Definition of done

- [x] Export of accounts, categories, transactions as CSV (German Excel-compatible) and JSON
- [x] Export format documented in `docs/`; you review it
- [x] Round-trip check: the export contains enough to rebuild the data

## Log

- 2026-11-17: Built. Format: [docs/export/export-format.md](../export/export-format.md).
  - **API** (contract-first, tag `export`): `GET /api/export/json` (schema `Export`, format version 1) and `GET /api/export/csv` (ZIP with `accounts.csv`, `categories.csv`, `bookings.csv`).
  - **Backend** (`export` module, read-only on the ledger schema as planned in ADR-0005): `DataExport` reads accounts, categories and bookings in one `REPEATABLE READ` transaction, parents before children, bookings by date and ID. `CsvExport` writes the same rows for German Excel: UTF-8 with BOM, `;`, CRLF, euros with decimal comma, dates `TT.MM.JJJJ`, RFC 4180 quoting.
  - Included: every account (closed too), category (archived too) and booking with IDs, cost types, flags and timestamps. Not included: change history, migration lineage, capture keys; balances and reports follow from the bookings.
  - **Frontend**: page "Export" under Verwaltung (sidebar, and the "Mehr" page on phones) with both downloads as plain links, file name with the date.
  - **Round trip** (`ExportApiIT`): fictional data with sub-account, closed account, archived category, transfer, correction and a note with `;`, quotes and a line break. Export → empty the ledger → insert the export with its IDs and move the sequences → export again: identical apart from `exportedAt`; balances and a year report unchanged. A second test checks that the CSV holds exactly the JSON values.
  - Format reviewed and accepted.
  - Verified: `./mvnw verify` green (159 unit, 162 integration tests), 171 frontend tests; downloads checked with curl against a throwaway database.
