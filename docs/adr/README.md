# Architecture Decision Records

Format: Michael Nygard ("Documenting Architecture Decisions", 2011), extended with an explicit options section.
Written by me, reviewed by Claude.

- One file per decision: `NNNN-short-title.md` (e.g. `0001-money-representation.md`).
- ADRs are **immutable** once `Accepted`. To change a decision, write a new ADR and set the old one to `Superseded by ADR-NNNN`.
- Status: `Proposed` → `Accepted` | `Rejected` → (`Deprecated` | `Superseded`).

## Index

| ADR | Title | Status | Work package |
|---|---|---|---|
| [0001](0001-money-representation.md) | Money representation & rounding | Accepted | WP-06 |
| [0002](0002-transfers-and-corrections.md) | Transfers and balance corrections | Accepted | WP-05 |
| [0003](0003-accounts.md) | Accounts model (kinds, hierarchy, scope, balances, closing) | Accepted | WP-34 |
| [0004](0004-categories.md) | Category model & evolution | Accepted | WP-07 |
| [0005](0005-architectural-style.md) | Architectural style & module boundaries | Accepted | WP-11 |
| [0006](0006-tech-stack.md) | Tech stack | Accepted | WP-12 |
| [0007](0007-backup-and-restore.md) | Backup & restore | Superseded by 0012 | WP-15 |
| [0008](0008-migration-pipeline.md) | Migration pipeline | Accepted, §3.1/§5/§6/§8 superseded by 0013 | WP-16 |
| [0009](0009-standing-orders.md) | Standing orders & recurring items | Accepted | WP-39 |
| [0010](0010-financing.md) | Financing & installments | Accepted | WP-42 |
| [0011](0011-brokerage-valuation.md) | Brokerage holdings & market value | Accepted | WP-49 |
| [0012](0012-backup-on-the-mac-mini.md) | Backup on the Mac mini | Accepted | WP-51 |
| [0013](0013-recurring-import.md) | Recurring Money Manager import | Accepted | WP-52 |
| [0014](0014-early-repayment-comparison.md) | Comparing an early repayment with keeping the money | Superseded by 0015 | WP-56 |
| [0015](0015-repayment-plans.md) | Repayment plans, scenarios compared by total wealth | Accepted | WP-57 |

## Planned ADRs

| Topic | Work package |
|---|---|
| ~~Money representation & rounding~~ → [ADR-0001](0001-money-representation.md) | WP-06 |
| ~~Transfers between own accounts~~ → [ADR-0002](0002-transfers-and-corrections.md) | WP-05 |
| ~~Category evolution (rename/split/merge)~~ → [ADR-0004](0004-categories.md) | WP-07 |
| ~~Migration identity & re-runnability~~ (dropped: reset and re-run, FR-IMP-3) | WP-08 |
| ~~Accounts model (hierarchy, derived vs. stored balances)~~ → [ADR-0003](0003-accounts.md) | WP-34 |
| ~~Capture availability~~ (dropped: online-only, see Q12) | WP-36 |
| Audit trail for transaction changes | WP-35 |
| ~~Architectural style & module boundaries~~ → [ADR-0005](0005-architectural-style.md) | WP-11 |
| ~~Tech stack~~ → [ADR-0006](0006-tech-stack.md) | WP-12 |
| Authentication (deferred to P2 with the login) | WP-14 |
| ~~Backup & restore~~ → [ADR-0007](0007-backup-and-restore.md) | WP-15 |
| ~~Import source extensibility (maybe: YAGNI?)~~ → [ADR-0008](0008-migration-pipeline.md) §8: one small port, no plugins | WP-16 |
| ~~Projections: computed vs. persisted~~ → [ADR-0009](0009-standing-orders.md) §6: computed | WP-39 |
