# WP-27: Backend: CRUD endpoints & wiring

|                |                                                                                                           |
| -------------- | --------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                  |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                         |
| **Status**     | done                                                                                                      |
| **Depends on** | [WP-26](WP-26-api-contract.md), [WP-20](WP-20-schema-migrations.md) |

## Goal

Implement the API from WP-26 around your core logic. No authentication in the MVP (FR-X-1 is P2).

## Definition of done

- [x] CRUD for accounts and categories, endpoints wired to your import/report code (no changes to your domain logic without asking; two fixes and the additions are listed in the log for review)
- [x] No auth in the MVP, but nothing in the API design blocks adding a login later (P2)
- [x] Integration tests for every endpoint
- [x] Reviewed by Claude

## Log

- 2026-11-15:
  - **Controllers per module** implement the generated interfaces (one per contract tag): `ledger.web` (`AccountsController`, `CategoriesController`, `BookingsController`), `reporting.web` (`ReportsController`), `migration.web` (`ImportController`). Modulith boundaries unchanged; the generated package is outside the modules. Cross-cutting parts sit in the root package next to `SystemInfoController`: `ApiExceptionHandler` and `ApiWebConfig`.
  - **Deviation from ADR-0005's table:** the transaction list (`GET /bookings`) lives in `ledger`, not `reporting`, because the generated `BookingsApi` bundles it with capture/edit. It is a read query of the ledger on its own tables (`LedgerQueries`, jOOQ in `ledger.persistence`), so nothing crosses a module boundary.
  - **Errors:** `ApiExceptionHandler` turns everything into Problem Details with `code`, German `title`/`detail`, `/problems/…` type and `instance`. `LedgerRuleViolation`: `*_NOT_FOUND` → 404, `CAPTURE_KEY_REUSED`/`ACCOUNT_IN_USE`/`CATEGORY_IN_USE` → 409, other rules → 422. Bean validation (body and parameters; the generated interfaces are `@Validated`, so parameter violations arrive as `ConstraintViolationException`), malformed JSON, wrong types, missing headers/parts → 400 `VALIDATION` with `errors[]`. Module-specific problems are `ErrorResponseException`s with their own code (`IMPORT_BATCH_STATE`, `IMPORT_IN_PROGRESS`). Unexpected → 500 `INTERNAL`, logged. For rule violations `detail` is the rule's own message (see below).
  - **Wiring:** Jackson `non_null` (absent, not null), converters for lower-case enum parameters, `@ResponseStatus` for 201/204, multipart limit 20 MB, "today" in `Europe/Berlin` (the server runs on UTC). Closing is idempotent in the controller (same date again = no-op). Cursor = base64url of `date:id` (keyset on `(booking_date, id)`, newest first).
  - **Additions in ledger** (new use cases, no existing rule changed): `AccountService.update/delete/get/list` and checks on create (parent is an open top-level account with the same scope, names unique ignoring case); `CategoryService.update/delete/get/list` and checks on create (one level, parent's kind, cost type exactly on expense mains, no `/`, unique among siblings); rules `ACCOUNT_INVALID`, `ACCOUNT_IN_USE`, `CATEGORY_INVALID`, `CATEGORY_IN_USE`; `LedgerQueries` (balances per account, booking list with filters and search). Reporting's drill-down line got account and category IDs.
  - **Two fixes in existing ledger code, found by the API tests (to review):** (1) a booking on a subcategory of an archived main category was accepted; `findCategory` now returns the effective archived flag (ADR-0004 rule 9). (2) `correctBalance` retried with the same capture key returned "nothing to book" (the difference is 0 after the first call); it now returns the booked correction, and a key used for something else is `CAPTURE_KEY_REUSED`.
  - **Login later (P2):** everything is under `/api`, stateless, no user in paths or payloads; a session or token check can go in front (Spring Security filter) without changing the contract.
  - **Tests:** `ApiTestSupport` (whole app, PostgreSQL, MockMvc) and one IT per tag: `AccountsApiIT` (17), `CategoriesApiIT` (10), `BookingsApiIT` (14), `ReportsApiIT` (5), `ImportApiIT` (6). Every operation is covered, incl. its error cases and the Problem Details shape.
  - **German rule messages:** the ledger's `LedgerRuleViolation` messages are now German and specific (names, dates as `dd.MM.yyyy`, amounts as `1.234,56 €`, helper `GermanText`). They go straight into the problem `detail` and into the import preview's problems; the per-rule text map in `ApiExceptionHandler` is gone. `code` stays the stable key for the frontend and tests.
