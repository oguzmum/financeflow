# Export format (version 1)

Full data export of FinanceFlow (FR-X-4, WP-38). It holds everything needed to rebuild the ledger in an empty
instance, in open formats, independent of the database backups (ADR-0007). Importing it back is not part of the MVP;
[Rebuilding](#rebuilding-an-empty-instance) describes how it would work, and `ExportApiIT` does exactly that.

| Where                 | What                                                    |
| --------------------- | ------------------------------------------------------- |
| App: Verwaltung → Export | Buttons for both downloads                          |
| `GET /api/export/json` | One JSON document (`application/json`)                 |
| `GET /api/export/csv`  | ZIP with `accounts.csv`, `categories.csv`, `bookings.csv` |

```sh
curl -o financeflow-export.json http://<host>/api/export/json
curl -o financeflow-export.zip  http://<host>/api/export/csv
```

## Content

- **All** accounts (closed ones too), **all** categories (archived ones too), **all** bookings (income, expenses,
  transfers, balance corrections), each with its database ID, so references between them stay valid.
- Read in one consistent snapshot (`REPEATABLE READ`): a booking saved during the export is either fully in it or not.
- **Not included:** the change history (`booking_history`, QA-13), the migration lineage (`import_source_row`), the
  capture keys (QA-12) and derived data. Balances and reports are not stored; they follow from the bookings
  (ADR-0002 §4), so a rebuilt instance shows the same numbers.
- The export is not a backup replacement: restoring after a failure uses the verified dumps (runbook).

## JSON

Schema `Export` in [`api/openapi.yaml`](../../api/openapi.yaml). Same conventions as the API: amounts in **cents** as
integers, dates `YYYY-MM-DD`, timestamps ISO 8601 with offset, enum values lower-case, absent fields left out (never
`null`).

```json
{
  "formatVersion": 1,
  "exportedAt": "2026-11-17T21:40:00.123+01:00",
  "accounts": [
    { "id": 1, "name": "Girokonto", "kind": "checking", "scope": "private",
      "createdAt": "…", "updatedAt": "…" },
    { "id": 4, "name": "Tagesgeld", "kind": "savings", "scope": "private", "parentId": 1,
      "createdAt": "…", "updatedAt": "…" }
  ],
  "categories": [
    { "id": 1, "name": "Wohnen", "kind": "expense", "costType": "fixed", "archived": false,
      "createdAt": "…", "updatedAt": "…" },
    { "id": 2, "name": "Miete", "kind": "expense", "parentId": 1, "archived": false,
      "createdAt": "…", "updatedAt": "…" }
  ],
  "bookings": [
    { "id": 1, "kind": "expense", "date": "2025-02-01", "amount": 80000, "accountId": 1, "categoryId": 2,
      "note": "Miete Februar", "createdAt": "…", "updatedAt": "…" },
    { "id": 2, "kind": "transfer", "date": "2025-02-05", "amount": 50000, "accountId": 1, "toAccountId": 4,
      "createdAt": "…", "updatedAt": "…" },
    { "id": 3, "kind": "correction", "date": "2025-03-31", "amount": 1500, "accountId": 1,
      "direction": "decrease", "note": "Kontoauszug", "createdAt": "…", "updatedAt": "…" }
  ]
}
```

(Fictional values.)

### Order

- `accounts`: top-level accounts first, then sub-accounts; each by ID.
- `categories`: main categories first, then subcategories; each by ID.
- `bookings`: by date, then ID.

Parents always come before their children, so each list can be inserted from top to bottom.

### Fields

**Account**

| Field       | Type          | Meaning                                                                   |
| ----------- | ------------- | ------------------------------------------------------------------------- |
| `id`        | integer       | Database ID                                                               |
| `name`      | string        | 1–60 characters, unique without regard to case                            |
| `kind`      | enum          | `checking`, `savings`, `cash`, `brokerage`                                |
| `scope`     | enum          | `private`, `business` (FR-ACC-5); a sub-account has its parent's scope    |
| `parentId`  | integer?      | Top-level account of a sub-account; one level only                        |
| `closedOn`  | date?         | Set once the account is closed (FR-ACC-0)                                 |
| `createdAt`, `updatedAt` | timestamp | As stored                                                    |

**Category**

| Field       | Type     | Meaning                                                                       |
| ----------- | -------- | ----------------------------------------------------------------------------- |
| `id`        | integer  | Database ID                                                                   |
| `name`      | string   | 1–60 characters, no `/`, unique among siblings without regard to case          |
| `kind`      | enum     | `income`, `expense`; a subcategory has its parent's kind                      |
| `parentId`  | integer? | Main category of a subcategory; one level only                                |
| `costType`  | enum?    | `fixed`, `variable`: exactly on expense main categories                       |
| `archived`  | boolean  | Archived categories keep their bookings but take no new ones                  |
| `createdAt`, `updatedAt` | timestamp | As stored                                                      |

**Booking**

| Field         | Type     | Meaning                                                                         |
| ------------- | -------- | ------------------------------------------------------------------------------- |
| `id`          | integer  | Database ID                                                                     |
| `kind`        | enum     | `income`, `expense`, `transfer`, `correction`                                   |
| `date`        | date     | Booking date                                                                    |
| `amount`      | integer  | Cents, always > 0; the kind gives the direction                                 |
| `accountId`   | integer  | The account; for transfers the source                                           |
| `toAccountId` | integer? | Transfers only: the target account                                              |
| `categoryId`  | integer? | Income and expenses only; a main or a subcategory of the same kind              |
| `direction`   | enum?    | Corrections only: `increase` or `decrease` of the balance                       |
| `note`        | string?  | Up to 200 characters                                                            |
| `description` | string?  | Up to 2000 characters                                                           |
| `createdAt`, `updatedAt` | timestamp | As stored                                                        |

Effect on balances (ADR-0002 §4): income `+amount` on `accountId`; expense `−amount`; transfer `−amount` on
`accountId` and `+amount` on `toAccountId`; correction `±amount` by `direction`.

## CSV (for German Excel)

The same three lists, same order, same column names as the JSON fields (one file per list), zipped.

- UTF-8 **with BOM** (Excel detects the encoding), separator `;`, line end CRLF, first line is the header.
- Amounts in **euros** with a decimal comma and no thousands separator: `800,00`, `12,34`.
- Booking dates and `closedOn` as `TT.MM.JJJJ`: `01.02.2025`.
- Timestamps (`createdAt`, `updatedAt`) ISO 8601 with offset, as in the JSON.
- Booleans `true`/`false`; enum values as in the JSON; an empty field means "absent".
- A field holding `;`, `"`, a line break or leading/trailing spaces is quoted, `"` doubled (RFC 4180). Notes can
  contain line breaks; Excel shows them inside the cell.
- Text is written as stored. A note starting with `=`, `+`, `-` or `@` is still text in the file, but Excel would
  treat it as a formula when the file is opened directly; Data → From Text/CSV avoids that.

| File             | Columns                                                                                                         |
| ---------------- | --------------------------------------------------------------------------------------------------------------- |
| `accounts.csv`   | `id;name;kind;scope;parentId;closedOn;createdAt;updatedAt`                                                      |
| `categories.csv` | `id;name;kind;parentId;costType;archived;createdAt;updatedAt`                                                   |
| `bookings.csv`   | `id;kind;date;amount;accountId;toAccountId;categoryId;direction;note;description;createdAt;updatedAt`          |

## Rebuilding an empty instance

What the round-trip test (`ExportApiIT.exportIsEnoughToRebuildEverything`) does, against an empty schema (Flyway
migrations applied, no rows):

1. Insert `accounts`, then `categories`, then `bookings` in file order with their exported IDs
   (`INSERT … OVERRIDING SYSTEM VALUE`). The helper columns of the schema follow from the export:
   `account.is_top_level = parentId absent`, `account.parent_is_top = true` for sub-accounts (else `NULL`);
   the same for `category.is_main` and `category.parent_is_main`.
2. Move the ID sequences past the imported IDs:
   `SELECT setval(pg_get_serial_sequence('<table>', 'id'), max(id) + 1, false) FROM <table>` for `account`,
   `category`, `booking`.

The test then exports again and compares: the second export equals the first (apart from `exportedAt`), and the
balances and a year report are identical.

## Versioning

`formatVersion` is `1`. It goes up when a field is added, renamed or changes meaning; readers should check it. The CSV
has no version field; its header line is the format.
