# Export format (version 3)

Full data export of FinanceFlow (FR-X-4, WP-38). It holds everything needed to rebuild the ledger in an empty
instance, in open formats, independent of the database backups (ADR-0007). Importing it back is not part of the MVP;
[Rebuilding](#rebuilding-an-empty-instance) describes how it would work, and `ExportApiIT` does exactly that.

| Where                 | What                                                    |
| --------------------- | ------------------------------------------------------- |
| App: Verwaltung → Export | Buttons for both downloads                          |
| `GET /api/export/json` | One JSON document (`application/json`)                 |
| `GET /api/export/csv`  | ZIP with `accounts.csv`, `categories.csv`, `bookings.csv`, `wish_items.csv`, `wishlist_settings.csv`, `savings_plan_etfs.csv`, `holding_positions.csv`, `holding_valuations.csv`, `holding_valuation_lines.csv` |

```sh
curl -o financeflow-export.json http://<host>/api/export/json
curl -o financeflow-export.zip  http://<host>/api/export/csv
```

## Content

- **All** accounts (closed ones too), **all** categories (archived ones too), **all** bookings (income, expenses,
  transfers, balance corrections), each with its database ID, so references between them stay valid.
- **All** wishes of the wishlist (open, bought and dropped, WP-48) and the wishlist settings (thresholds and the
  category of the planned line). Age, highlight and the planned wishlist expense are derived, not exported.
- The ETFs of the savings plan (WP-46) and the depot holdings (WP-49): positions, valuations (Stichtage) and their
  lines. The savings plan ETFs are in it because positions link to them. Market value, gain, shares and price per
  unit are derived (ADR-0011), not exported.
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
  "formatVersion": 3,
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
  ],
  "wishItems": [
    { "id": 1, "name": "Fahrrad", "price": 120000, "expectedPrice": 90000, "addedOn": "2025-06-01",
      "priority": "high", "excludeFromExpenses": false, "status": "open", "createdAt": "…", "updatedAt": "…" },
    { "id": 2, "name": "Lampe", "price": 4999, "addedOn": "2025-01-10", "priority": "medium",
      "excludeFromExpenses": true, "status": "bought", "closedOn": "2025-02-01", "paidPrice": 3999,
      "createdAt": "…", "updatedAt": "…" }
  ],
  "wishlistSettings": { "noticeDays": 90, "longDays": 365, "plannedCategoryId": 2, "updatedAt": "…" },
  "savingsPlanEtfs": [
    { "id": 1, "name": "Welt-ETF", "isin": "IE00B4L5Y983", "status": "held", "targetPermille": 1000,
      "position": 0, "createdAt": "…", "updatedAt": "…" }
  ],
  "holdingPositions": [
    { "id": 1, "accountId": 5, "name": "Welt-ETF", "isin": "IE00B4L5Y983", "savingsPlanEtfId": 1,
      "archived": false, "position": 0, "createdAt": "…", "updatedAt": "…" }
  ],
  "holdingValuations": [
    { "id": 1, "accountId": 5, "date": "2025-04-30", "cash": -1250, "note": "Depotauszug",
      "createdAt": "…", "updatedAt": "…" }
  ],
  "holdingValuationLines": [
    { "valuationId": 1, "positionId": 1, "value": 125000, "units": "12.5" }
  ]
}
```

(Fictional values.)

### Order

- `accounts`: top-level accounts first, then sub-accounts; each by ID.
- `categories`: main categories first, then subcategories; each by ID.
- `bookings`: by date, then ID.
- `wishItems`: by ID.
- `savingsPlanEtfs`: by list position.
- `holdingPositions`: by account, then position; `holdingValuations`: by account, then date;
  `holdingValuationLines`: by valuation, then position.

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

**Wish** (`wishItems`, WP-48)

| Field                 | Type     | Meaning                                                                         |
| --------------------- | -------- | ------------------------------------------------------------------------------- |
| `id`                  | integer  | Database ID                                                                     |
| `name`                | string   | 1–80 characters; not unique                                                     |
| `price`               | integer  | List price in cents, > 0                                                        |
| `expectedPrice`       | integer? | What I'll probably pay, cents ≥ 0; counts instead of `price` if set             |
| `addedOn`             | date     | On the list since                                                               |
| `reason`              | string?  | Up to 200 characters                                                            |
| `priority`            | enum     | `high`, `medium`, `low`                                                         |
| `url`                 | string?  | Shop link, `http(s)://` only                                                    |
| `note`                | string?  | Up to 2000 characters                                                           |
| `excludeFromExpenses` | boolean  | Not counted into the planned wishlist expense                                   |
| `status`              | enum     | `open`, `bought`, `dropped`                                                     |
| `closedOn`            | date?    | Bought or dropped on (set exactly for `bought` and `dropped`), ≥ `addedOn`      |
| `paidPrice`           | integer? | `bought` only (required there): cents ≥ 0                                       |
| `dropReason`          | string?  | `dropped` only, up to 200 characters                                            |
| `createdAt`, `updatedAt` | timestamp | As stored                                                                |

**Wishlist settings** (`wishlistSettings`, one object)

| Field               | Type     | Meaning                                                                      |
| ------------------- | -------- | ---------------------------------------------------------------------------- |
| `noticeDays`        | integer  | From this age on an open wish is "lange" (1–3650)                            |
| `longDays`          | integer  | From this age on it is "sehr lange" (1–3650, > `noticeDays`)                 |
| `plannedCategoryId` | integer? | Expense category of the planned wishlist line; absent = no planned line      |
| `updatedAt`         | timestamp | As stored                                                                   |

**Savings plan ETF** (`savingsPlanEtfs`)

| Field            | Type      | Meaning                                                        |
| ---------------- | --------- | -------------------------------------------------------------- |
| `id`             | integer   | Database ID                                                    |
| `name`           | string    | 1–60 characters, unique without regard to case                 |
| `isin`           | string?   | 12 characters, check digit valid                               |
| `status`         | enum      | `held`, `planned`                                              |
| `targetPermille` | integer   | Target share in ‰ (0–1000)                                     |
| `position`       | integer   | 0-based list order                                             |
| `note`           | string?   | Free text                                                      |
| `createdAt`, `updatedAt` | timestamp | As stored                                              |

**Depot position** (`holdingPositions`, WP-49)

| Field              | Type      | Meaning                                                               |
| ------------------ | --------- | --------------------------------------------------------------------- |
| `id`               | integer   | Database ID                                                           |
| `accountId`        | integer   | The depot (account of kind `brokerage`)                               |
| `name`             | string    | 1–60 characters, unique per depot without regard to case              |
| `isin`             | string?   | 12 characters, check digit valid, unique per depot                    |
| `savingsPlanEtfId` | integer?  | Linked savings plan ETF; at most one position per depot per ETF       |
| `archived`         | boolean   | No longer held; stays in old valuations                               |
| `position`         | integer   | 0-based order within the depot                                        |
| `createdAt`, `updatedAt` | timestamp | As stored                                                       |

**Valuation** (`holdingValuations`, Stichtag)

| Field       | Type      | Meaning                                                               |
| ----------- | --------- | --------------------------------------------------------------------- |
| `id`        | integer   | Database ID                                                           |
| `accountId` | integer   | The depot; one valuation per depot and date                           |
| `date`      | date      | Stichtag, not in the future                                           |
| `cash`      | integer   | Cash at the broker in cents, may be negative                          |
| `note`      | string?   | Up to 200 characters                                                  |
| `createdAt`, `updatedAt` | timestamp | As stored                                                  |

**Valuation line** (`holdingValuationLines`)

| Field         | Type     | Meaning                                                                       |
| ------------- | -------- | ----------------------------------------------------------------------------- |
| `valuationId` | integer  | The valuation                                                                 |
| `positionId`  | integer  | The position (same depot)                                                     |
| `value`       | integer  | Value in cents, ≥ 0                                                           |
| `units`       | string?  | Units as a decimal string (`"12.5"`, up to 6 decimals, no trailing zeros), > 0 |

Market value of a valuation = Σ `value` + `cash` (ADR-0011).

Effect on balances (ADR-0002 §4): income `+amount` on `accountId`; expense `−amount`; transfer `−amount` on
`accountId` and `+amount` on `toAccountId`; correction `±amount` by `direction`.

## CSV (for German Excel)

The same lists, same order, same column names as the JSON fields (one file per list), zipped.

- UTF-8 **with BOM** (Excel detects the encoding), separator `;`, line end CRLF, first line is the header.
- Amounts in **euros** with a decimal comma and no thousands separator: `800,00`, `12,34`.
- Booking dates, `closedOn`, `addedOn` and valuation dates as `TT.MM.JJJJ`: `01.02.2025`. Wish prices, valuation
  `cash` and line `value` in euros like amounts; `units` with a decimal comma (`12,5`).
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
| `wish_items.csv` | `id;name;price;expectedPrice;addedOn;reason;priority;url;note;excludeFromExpenses;status;closedOn;paidPrice;dropReason;createdAt;updatedAt` |
| `wishlist_settings.csv` | `noticeDays;longDays;plannedCategoryId;updatedAt` (one data line)                                        |
| `savings_plan_etfs.csv` | `id;name;isin;status;targetPermille;position;note;createdAt;updatedAt`                                   |
| `holding_positions.csv` | `id;accountId;name;isin;savingsPlanEtfId;archived;position;createdAt;updatedAt`                          |
| `holding_valuations.csv` | `id;accountId;date;cash;note;createdAt;updatedAt`                                                       |
| `holding_valuation_lines.csv` | `valuationId;positionId;value;units`                                                               |

## Rebuilding an empty instance

What the round-trip test (`ExportApiIT.exportIsEnoughToRebuildEverything`) does, against an empty schema (Flyway
migrations applied, no rows):

1. Insert `accounts`, then `categories`, then `bookings` in file order with their exported IDs
   (`INSERT … OVERRIDING SYSTEM VALUE`). The helper columns of the schema follow from the export:
   `account.is_top_level = parentId absent`, `account.parent_is_top = true` for sub-accounts (else `NULL`);
   the same for `category.is_main` and `category.parent_is_main`.
2. Insert `wishItems` with their IDs (after the categories, nothing references them). Write `wishlistSettings` into
   the one row of `wishlist_settings` (`id = 1`; the migration creates it, so update it, or insert it if it's missing).
3. Insert `savingsPlanEtfs` (`savings_plan_etf`), then `holdingPositions` (`holding_position`), then
   `holdingValuations` (`holding_valuation`, `date` → `valuation_date`), then `holdingValuationLines`
   (`holding_valuation_line`, `units` as `numeric`), each with its IDs.
4. Move the ID sequences past the imported IDs:
   `SELECT setval(pg_get_serial_sequence('<table>', 'id'), coalesce(max(id), 0) + 1, false) FROM <table>` for
   `account`, `category`, `booking`, `wish_item`, `savings_plan_etf`, `holding_position`, `holding_valuation`.

The test then exports again and compares: the second export equals the first (apart from `exportedAt`), and the
balances and a year report are identical.

## Versioning

`formatVersion` is `3`. It goes up when a field is added, renamed or changes meaning; readers should check it. The CSV
has no version field; its header line is the format.

| Version | Change |
| ------- | ------ |
| 1 | Accounts, categories, bookings (WP-38) |
| 2 | Plus `wishItems` and `wishlistSettings`, CSV `wish_items.csv` and `wishlist_settings.csv` (WP-48) |
| 3 | Plus `savingsPlanEtfs`, `holdingPositions`, `holdingValuations`, `holdingValuationLines` and the four CSV files (WP-49) |
