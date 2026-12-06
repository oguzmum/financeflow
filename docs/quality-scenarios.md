# Quality attribute scenarios

> Makes the quality attributes from [requirements §4](requirements.md#4-quality-attributes) concrete and testable (WP-03), and ranks them.
> Format: SEI six-part scenario (Bass, Clements, Kazman, _Software Architecture in Practice_, ch. 3–4): **source → stimulus → environment → artifact → response → response measure**.
> Status: 2026-11-10. Written by Claude from a Q&A session, reviewed by me. **S-7.x updated 2026-12-06 (WP-51, ADR-0012):** Money Manager stays the source, monthly dump on the Mac mini, no MacBook copy, no restore check.

## Top 3

1. **QA-7 Data safety.** ~~After cutover, FinanceFlow is the only copy of my financial history.~~ Since 2026-12 Money Manager stays the source of the bookings (PLAN-2026-12); what only FinanceFlow holds is the import history and the planning data.
2. **QA-1 Money correctness.** Every cent right, every sum consistent.
3. **QA-2 Correct migration.** It happens once, and everything builds on it.

Rule for trade-offs: when one of these conflicts with anything else (speed of development, features, elegance), the top 3 win, in this order.

## Utility tree

Importance and difficulty: **H**igh / **M**edium / **L**ow. Ranked by importance first, then difficulty. Only the top 3 were ranked by me directly; the rest is Claude's proposal from the requirements and the ADRs.

| Attribute | Refinement | Scenario | Importance | Difficulty |
|---|---|---|---|---|
| QA-7 Data safety | Host disk dies | [S-7.1](#s-71-server-disk-dies) | H | M |
| | Backups silently broken | [S-7.2](#s-72-a-backup-is-broken) | H | M |
| | My own mistake (bad edit, broken migration) | [S-7.3](#s-73-i-destroy-data-myself) | H | L |
| QA-1 Money correctness | Exact amounts end to end | [S-1.1](#s-11-amounts-are-exact-end-to-end) | H | L |
| | Totals always agree | [S-1.2](#s-12-totals-always-agree) | H | L |
| QA-2 Correct import | Completeness | [S-2.1](#s-21-nothing-lost-nothing-invented) | H | H |
| | Balances match Money Manager | [S-2.2](#s-22-balances-match-money-manager) | H | H |
| | Reproducible | [S-2.3](#s-23-re-run-gives-the-same-result) | H | M |
| | Month by month without duplicates or gaps | [S-2.4](#s-24-a-month-imported-again-replaces-itself) | H | M |
| QA-3 Transfers ≠ expenses | | [S-3.1](#s-31-a-transfer-never-changes-income-or-expenses) | H | L |
| QA-11 Mobile capture | | [S-11.1](#s-111-capture-on-the-phone) | H | M |
| QA-12 Capture availability | Retry/double tap | [S-12.1](#s-121-double-tap-or-retry) | M | M |
| QA-10 Maintainability | | (no scenario yet; WP-11/12) | M | M |
| QA-4 Category evolution | | [S-4.1](#s-41-renaming-a-category-changes-no-total) | M | L |
| QA-9 Performance | | [S-9.1](#s-91-reports-stay-fast-with-10-the-data) | M | L |
| QA-14 Portability | | [S-14.1](#s-141-move-to-another-host) | M | L |
| QA-8 Security | | (LAN/VPN only, C-9; WP-14 in P2) | M | L |
| QA-13 Auditability | | (WP-35 ADR) | L | M |
| QA-5 Projections, QA-6 Import sources | | (P2/P3) | L | L |

Reading the tree: the **H/H** cells (migration completeness and balances) are where the architecture effort and the tests should go first. **H/L** cells are already mostly solved by structure (ADR-0001 to ADR-0004) and only need tests that keep them solved.

## Scenarios

### S-7.1 Host disk dies

| Part | |
|---|---|
| Source | Hardware |
| Stimulus | The Mac mini's disk fails completely, or Docker Desktop is reset |
| Environment | Normal operation, Money Manager is the source of the bookings |
| Artifact | Database and the dump folder (same disk) |
| Response | Fresh installation following the runbook; restore the dump if one survived (e.g. Time Machine), else import the full Money Manager history again and re-enter the planning data |
| Response measure | **No booking lost** (Money Manager). Planning data: at most the changes since the last monthly dump, or all of it if no dump survived. **No cloud copy** (C-4). **Usable again within one evening.** |

### S-7.2 A backup is broken

| Part | |
|---|---|
| Source | Backup job |
| Stimulus | The monthly dump fails, stops running, or is unreadable |
| Environment | Normal operation |
| Artifact | Dump script (`deploy/mac/backup.sh`) |
| Response | The script checks each dump with `pg_restore --list` and writes a status file; the app warns when the last run failed or the newest dump is older than 35 days. No automatic restore (ADR-0012, Q8) |
| Response measure | A failed or missing dump is **visible in the app** at the next run, at the latest after 35 days. Once a year: a manual restore into a separate compose project (also proves S-14.1). |

### S-7.3 I destroy data myself

| Part | |
|---|---|
| Source | Me |
| Stimulus | I delete or overwrite bookings by mistake, or a migration script corrupts data |
| Environment | Normal operation |
| Artifact | Database |
| Response | Restore the last dump (monthly, or the one taken before the upgrade), then import the months since from Money Manager |
| Response measure | Bookings: none lost. Planning data: ≤ 1 month of changes; **0 for an upgrade** (dump right before). Only the newest dump is kept (F3), so a mistake older than a month can't be undone from a dump. |

### S-1.1 Amounts are exact end to end

| Part | |
|---|---|
| Source | Me |
| Stimulus | I capture `0,10 €`, `0,20 €` and `1.234,56 €` |
| Environment | Normal operation, phone or desktop |
| Artifact | Whole chain: input → API → DB → report → display |
| Response | Stored as 10, 20 and 123456 cents (ADR-0001); displayed in German format |
| Response measure | **0 cents deviation** anywhere in the chain. Covered by tests at each boundary (parsing, JSON, formatting). |

### S-1.2 Totals always agree

| Part | |
|---|---|
| Source | Me |
| Stimulus | I open the expenses view for a year |
| Environment | Any data, including migrated history and corrections |
| Artifact | Reporting queries (WP-25) |
| Response | Cells, main-category subtotals, fixed/variable subtotals, month totals and the year total are shown |
| Response measure | Year total = Σ month totals = Σ main-category subtotals = Σ fixed + variable, **to the cent**. Checked by an automated test over generated data. |

### S-2.1 Nothing lost, nothing invented

| Part | |
|---|---|
| Source | Me |
| Stimulus | I import a Money Manager export: the full history (first import) or one month |
| Environment | First import: empty database seeded from the migration file (ADR-0004). Later: mappings in the database (ADR-0013) |
| Artifact | Import pipeline (WP-16, WP-22–24, WP-52) |
| Response | Every data line becomes part of a booking or a rejected row with a reason; nothing is persisted before I confirm the preview |
| Response measure | **Data lines in the CSV = rows in `import_source_row` of that import** (exactly). Every imported booking has ≥ 1 source line; every transfer has exactly 2. 0 unexplained rejections. |

### S-2.2 Balances match Money Manager

| Part | |
|---|---|
| Source | Me |
| Stimulus | Migration finished |
| Environment | Before cutover, with Money Manager's balances noted on the cutover date |
| Artifact | Migrated data, balance view |
| Response | Compare each account's balance in FinanceFlow with Money Manager's |
| Response measure | **0 cents difference for every account**, including closed ones (which must be 0). Any difference blocks the cutover (WP-33). |

### S-2.3 Re-run gives the same result

| Part | |
|---|---|
| Source | Me |
| Stimulus | Reset the database and run the first import again with the same CSV and migration file |
| Environment | Trial runs on the empty database |
| Artifact | Import pipeline |
| Response | Same bookings are created |
| Response measure | Identical booking count, identical balance per account, identical year totals per category (IDs may differ). |

### S-2.4 A month imported again replaces itself

| Part | |
|---|---|
| Source | Me |
| Stimulus | I import a month that is already imported (corrected in Money Manager, or the running month again), or skip a month |
| Environment | After the first import (ADR-0013) |
| Artifact | Import pipeline, period and gap rules |
| Response | The bookings dated in the file's period are replaced; a gap blocks the import and names the missing months |
| Response measure | Importing the same file twice gives the **same booking count and balances** as once. A gap is never committed. Tested in `RecurringImportIT`. |

### S-3.1 A transfer never changes income or expenses

| Part | |
|---|---|
| Source | Me |
| Stimulus | I transfer 100 € from Girokonto to Tagesgeld |
| Environment | Normal operation |
| Artifact | Booking model, reports |
| Response | Girokonto −100 €, Tagesgeld +100 €, in the same booking (ADR-0002) |
| Response measure | **0 € change** in every income and expense total; group and total wealth unchanged. Same for a balance correction (except the corrected account's balance). |

### S-4.1 Renaming a category changes no total

| Part | |
|---|---|
| Source | Me |
| Stimulus | I rename a category that has bookings back to 2019 |
| Environment | Normal operation |
| Artifact | Category model (ADR-0004), reports |
| Response | All history shows the new name |
| Response measure | Every report for every year is **identical to the cent** before and after; only the label changes. (Merge/split: P2, same measure for grand totals.) |

### S-9.1 Reports stay fast with 10× the data

| Part | |
|---|---|
| Source | Me |
| Stimulus | I open the year report, the balances overview or the transaction list |
| Environment | Reference machine (C-8), shared with other services; synthetic dataset of **10× today's volume (~150k bookings)** |
| Artifact | Backend + database |
| Response | Page data is returned |
| Response measure | **p95 server time < 300 ms** per request, measured by a repeatable benchmark script. No caches (ADR-0003 rule 6). |

### S-11.1 Capture on the phone

| Part | |
|---|---|
| Source | Me |
| Stimulus | I want to log a coffee right after paying |
| Environment | Phone, VPN already connected, app open in the browser or as home-screen icon |
| Artifact | Capture UI (WP-37) |
| Response | Booking is saved and confirmed |
| Response measure | **< 15 s** from tapping the app icon to the confirmation, median of 10 timed captures. |

### S-12.1 Double tap or retry

| Part | |
|---|---|
| Source | Me / flaky mobile network |
| Stimulus | I tap "Speichern" twice, or the request is retried after a timeout |
| Environment | Phone over VPN, unstable connection |
| Artifact | Capture API (WP-35) |
| Response | The booking is stored once; the second request returns the same result |
| Response measure | **Exactly 1 booking** in 100 % of retries (automated test). |

### S-14.1 Move to another host

| Part | |
|---|---|
| Source | Me |
| Stimulus | I move FinanceFlow to another machine |
| Environment | New machine with Docker, the newest backup |
| Artifact | Deployment, config, backup/restore |
| Response | Install, configure via environment variables, restore the backup |
| Response measure | **One evening (≤ 3 h hands-on)**, following the runbook. No host-specific paths. |

## Follow-ups

- requirements §4: top 3 named; QA-7 and QA-9 rows updated with these measures.
- WP-15 (backup ADR): nightly dump on the server, automatic pull to the MacBook (excluded from iCloud), restore check after each backup, retention ≥ 30 days, runbook.
- WP-18/WP-28: show backup status and the "last off-machine copy > 3 days" warning in the app. Open question: how does the server learn that the MacBook pulled a dump? (E.g. the Mac job touches a marker file over SSH after a successful copy.)
- WP-25: benchmark script with a synthetic 10× dataset.
- WP-33: S-2.1 to S-2.3 are the cutover acceptance criteria.
