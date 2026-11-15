# WP-20: MVP schema migrations

|                |                                                                  |
| -------------- | ---------------------------------------------------------------- |
| **Owner**      | `me`                                                             |
| **Phase**      | 6 · Build: core logic                                            |
| **Status**     | done                                                             |
| **Depends on** | [WP-09](WP-09-er-diagram.md), [WP-19](WP-19-project-skeleton.md) |

## Goal

Implement the ER design from WP-09 as versioned migrations.

## Definition of done

- [x] Migrations create all MVP tables, constraints and indexes
- [x] No category seed (requirements §2.4). Only what the app technically needs to start
- [x] Constraint tests: invalid data is rejected by the DB, covering every DB-enforced invariant in [er-mvp.md](../diagrams/er-mvp.md) (start from `er-mvp-checks/constraint-tricks.sql`, e.g. sub-account with another scope, expense on an income category, transfer without target)
- [x] Reviewed by Claude

## Learning goals & concepts

- Expand/contract migrations
- Testing against a real Postgres (Testcontainers or a throwaway DB) instead of mocks

## Log

- 2026-11-15:
  - `V2__mvp_schema.sql` (V1 stays untouched so existing dev databases don't fail Flyway's checksum): `account`, `category`, `booking`, `import_source_row` with all invariants from er-mvp.md, the indexes from its index table, no seed data. Every constraint is named (`<table>_<rule>`) and tagged with its invariant ID.
  - `SchemaConstraintsIT`: 55 tests against PostgreSQL 18.6 (Testcontainers + Flyway, one rolled-back transaction per test). Failures are asserted by **constraint name**, not just SQLState, so a test can't pass because a different constraint fired. Covers A1–A7, C1–C6, B1–B6, I1–I4 plus delete restrictions and the `updated_at` trigger. Replaces `er-mvp-checks/constraint-tricks.sql` as the source of truth.
  - **Decision `updated_at`:** trigger (`set_updated_at()`), not the app. One rule that no write path can forget (jOOQ, migration, psql). Cascaded updates (scope/kind) touch `updated_at` too.
  - **Deferred:** balance views `account_movement`/`account_balance` → WP-25 (reporting, needs real queries to shape them). DB roles and `GRANT`s (app / read-only) → WP-32; until then the app connects as the owner.
  - **Not done:** expand/contract (learning goal). Nothing to migrate yet with the first schema; practise it on the first real schema change (likely WP-35, idempotency key).
  - `./mvnw verify` green; jOOQ now generates the table classes into `financeflow.ledger.schema`.
