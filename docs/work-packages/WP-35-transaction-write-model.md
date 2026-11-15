# WP-35: Transaction write model: capture, edit, delete

|                |                                                                                                |
| -------------- | ---------------------------------------------------------------------------------------------- |
| **Owner**      | `me`                                                                                           |
| **Phase**      | 6 · Build: core logic                                                                          |
| **Status**     | done                                                                                           |
| **Depends on** | [WP-05](WP-05-transfers.md), [WP-20](WP-20-schema-migrations.md), [WP-21](WP-21-money-type.md) |

## Goal

Core logic for capturing and changing transactions now that FinanceFlow is the source of truth (FR-TX-1…3, QA-13).

## Definition of done

- [x] Use cases implemented: create income/expense, create transfer, edit, delete, with all invariants from WP-04/05 enforced
- [x] Double submit (double tap, client retry on a flaky connection) never creates a duplicate transaction (QA-12). Mechanism decided and tested
- [x] Decided: audit trail needed (QA-13)? If so, implemented (history table, trigger, or app-level)
- [x] Decided: concurrent edits (two browser tabs) handled with optimistic locking, or explicitly accepted as a risk
- [x] Decided: delete = hard delete or soft delete?
- [x] Tests for every invariant; reviewed by Claude

## Learning goals & concepts

- Command / use-case layer (application services)
- Optimistic locking (version column)
- Audit tables vs. temporal tables vs. event log
- Validation: where it lives (DB, domain, API), and why some of it lives in more than one place
- Idempotent POST: client-generated IDs vs. idempotency keys vs. "just disable the button" (and why the last isn't enough)

## Reading

- Fowler, _PoEAA_: Optimistic Offline Lock
- PostgreSQL wiki: Audit trigger

## Log

- 2026-11-15: decisions
  - **Double submit (QA-12): idempotency key.** The capture form generates one UUID per capture; it's stored in `booking.capture_key` (`UNIQUE`, `NULL` for imports). Same key + same content → the existing booking's id; same key + different content → `CAPTURE_KEY_REUSED`. The insert uses `ON CONFLICT (capture_key) DO NOTHING`, so two parallel requests can't both insert. "Just disable the button" doesn't help when the *response* gets lost and the client retries.
  - **Audit trail (QA-13): trigger-based history.** `booking_history` gets the old row as `jsonb` on every `UPDATE`/`DELETE` (trigger `booking_record_history`), so no write path can skip it. No FK to `booking`, so a deleted booking's history stays.
  - **Concurrent edits: risk accepted.** Single user; last write wins. Every overwritten state is still in `booking_history`, so nothing is lost for good.
  - **Delete: hard delete.** No `deleted_at` filter in every balance/report query; the history table makes a delete recoverable.
- 2026-11-15: implementation
  - `V3__booking_write_model.sql`: `capture_key`, `booking_history` + trigger, and the view **`account_movement`** (the single balance rule, ADR-0002 §4). The view was planned for WP-25 (see WP-20), but the closed-account rules need balances now. Expand-only change (nullable column, new table/view), so no contract step needed.
  - Domain (`ledger.domain`, framework-free): `Booking` record with factories per kind; its constructor checks the single-row rules B1–B4, B6 before any SQL runs (DB stays the backstop). Port `BookingRepository`, `LedgerRuleViolation` with a stable `Rule` code for the API (WP-27).
  - `BookingService` (module API): `create`, `edit`, `delete`, `correctBalance`, `balance`. One transaction per call. Cross-row rules: account/category exist, category kind matches, no *new* use of an archived category (C7; existing bookings may keep theirs), no booking after `closedOn`, and **a closed account's balance must stay 0 after any write** (checked after the write inside the transaction; covers ADR-0003 rule 14 for create, edit and delete, including moving a booking away from a closed account).
  - `correctBalance` (FR-ACC-8): books the difference to the counted balance as of the correction date; a difference of 0 books nothing.
  - Adapter `JooqBookingRepository`; jOOQ maps `account_movement.amount` to `Money` too.
  - Validation lives in three places on purpose: domain (clear messages, no DB round trip), service (rules across rows), DB constraints (last line, also for psql and the migration).
  - Tests: `BookingTest` (8), `BookingServiceIT` (24, no test transaction, so rollback after a rejected write is proven). `PostgresTestConfiguration` shared with `ApplicationIT`.
  - Open for WP-24: the migration module will call `BookingService` with `ledger.domain` types, so `ledger.domain` needs to become a named interface then.
