# WP-26: API contract for the MVP

|                |                                                                                                                           |
| -------------- | ------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `me`                                                                                                                      |
| **Phase**      | 6 · Build: core logic                                                                                                     |
| **Status**     | done                                                                                                                      |
| **Depends on** | [WP-11](WP-11-adr-architectural-style.md), [WP-18](WP-18-mvp-screen-design.md), [WP-35](WP-35-transaction-write-model.md) |

## Goal

Define the HTTP API between frontend and backend, so Claude can implement against it.

## Definition of done

- [x] Endpoints for accounts, categories, mappings, import batches (upload, preview, mapping, commit, undo), reports, transactions (mappings and undo read against ADR-0008, see log)
- [x] Money and date representation in JSON fixed (consistent with WP-06)
- [x] Error format fixed
- [x] Written as OpenAPI or a concise Markdown spec; reviewed by Claude

## Learning goals & concepts

- Resource modeling in REST; modeling _processes_ (import batch) as resources
- Problem Details (RFC 9457)

## Reading

- RFC 9457
- Zalando RESTful API Guidelines (selected chapters)

## Notes

If WP-12 chooses server-side rendering (e.g. htmx), this shrinks to a route/handler list.

## Log

- 2026-11-15:
  - **Written before WP-18** (screen designs still open): the contract follows the MVP requirements and what the backend already does (WP-24, WP-25, WP-35). If the screens need more (e.g. extra fields in a list), WP-18/WP-27 extend the contract; a change breaks both generated sides at compile time.
  - **Spec:** [`api/openapi.yaml`](../../api/openapi.yaml) (OpenAPI 3.1, contract-first per ADR-0006). Conventions are in its `info.description`. Both generators run in the build: Spring interfaces (`generated.financeflow.api`, one per tag) and TypeScript types (`frontend/src/api/schema.d.ts`).
  - **Resources:** `accounts` (list with balance and group balance, CRUD, `PUT …/closure` for the one-way close, `POST …/balance-corrections`), `categories` (both trees, CRUD, archive via `PATCH`), `bookings` (capture, get, replace, delete, list with filters, text search and cursor paging), `reports` (years, year matrix, cell drill-down by query parameters), `import/batches` (multipart upload → batch with preview, `current`, `…/commit`, `DELETE` = discard).
  - **DoD read against ADR-0008:** no mapping endpoints: mappings live in the private migration file; the preview returns unmapped names as paste-ready YAML, I fix the file and upload again. No undo endpoint: undo is the reset script (ADR-0008 §6, WP-33 runbook).
  - **JSON:** amounts integer cents (ADR-0001), booking amounts positive (kind gives direction), balances and report sums signed; dates `YYYY-MM-DD`; enums lower-case as in the DB; optional fields are absent, never `null`.
  - **Errors:** RFC 9457 Problem Details with an extra stable `code` (ledger rule names such as `CATEGORY_ARCHIVED`, plus `VALIDATION`, `NOT_FOUND`, `ACCOUNT_IN_USE`, `CATEGORY_IN_USE`, `IMPORT_BATCH_STATE`, `IMPORT_IN_PROGRESS`) and `errors[]` for field validation. `detail` is German for the user. `400` invalid input, `404` unknown ID, `409` state conflicts (references, reused idempotency key, batch state), `422` a ledger rule rejects a well-formed request.
  - **Processes as resources:** closing an account is a `closure` sub-resource (idempotent `PUT`); the import is a batch with a state (state diagram `state-import-batch.md`), `commit` is a sub-resource because it changes the ledger, not the batch's content. Idempotent capture via the `Idempotency-Key` header (QA-12), also for balance corrections.
  - **Generator-friendly choices:** `BookingInput` is one flat schema with `kind` instead of `oneOf` (the ledger checks the combinations, `422 BOOKING_INVALID`); the generated interfaces return bodies (`useResponseEntity=false`), so every operation has one success status (balance correction: `200` with an optional `booking` instead of `201`/`204`).
  - **Notes for WP-27:** set Jackson to leave out `null`s; register converters for lower-case enum query parameters (`?scope=private`); `@ResponseStatus` for `201`/`204`; map `LedgerRuleViolation` to `422` Problem Details (not-found rules to `404`, `CAPTURE_KEY_REUSED` to `409`); the drill-down must return full `Booking`s (the reporting query returns fewer fields today); upload size limit for the import.
  - Reviewed: accepted as written.
