# ADR-0012: Backup on the Mac mini

- **Status:** Accepted
- **Date:** 2026-12-06
- **Supersedes:** [ADR-0007](0007-backup-and-restore.md)
- **Related:** QA-7, QA-14, C-1, C-4, S-7.1, S-7.2, S-7.3, S-14.1, ADR-0005, ADR-0006, [c4-container.md](../diagrams/c4-container.md), [PLAN-2026-12](../work-packages/PLAN-2026-12-mac-mini-and-monthly-import.md) (Q6–Q10, F2, F3), WP-50, WP-51, WP-52

## Context

ADR-0007 was written for a world where FinanceFlow is the **only** copy of my finances: nightly dumps, a sidecar
container that restore-checks every dump, a MacBook that pulls a copy over SSH, a marker file and a banner. That world
is gone (PLAN-2026-12):

- **Money Manager stays the source.** FinanceFlow gets its bookings by CSV import, once the full history and then one
  month at a time (WP-52). Losing the FinanceFlow database costs an evening of re-importing, not my history. What is
  only in FinanceFlow is planning data (standing orders, financings, savings plan, car costs, wishlist), and it changes
  rarely.
- **One machine.** The Mac mini is host and work machine at once (WP-50). There is no second device that pulls copies.
- **Docker Desktop** keeps the database volume inside its VM disk image. That file is not a backup (runbook).
- I want something simple enough that it just runs (WP-51 goal).

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| Where the dump job runs | **Shell script on the host, launchd** (`deploy/mac/backup.sh`) | Keep the sidecar (one more image to build for arm64, restore check, cron inside a container); dump from the app (backups must not depend on the app, ADR-0005) |
| How often | **Monthly** (Q7): launchd checks daily, dumps only if the newest dump is older than 30 days | Nightly (pointless with monthly imports); only before upgrades (planning data would never be dumped) |
| Where | **A folder on the Mac, path from `BACKUP_DIR`** (Q6) | Docker volume (lives in the VM disk image, same failure as the data); external disk (not always attached) |
| How many | **Latest only**, `BACKUP_KEEP` default 1 (F3) | 12 monthly (Money Manager can always be imported again; planning data changes rarely) |
| Check | **Checksum + `pg_restore --list`** (Q8) | Restore into a throwaway PostgreSQL after every dump (the sidecar's main job; heavy for a monthly dump of re-importable data) |
| Alerting | **Slim warning in the app** from a status file (Q9) | macOS notification (`osascript` from launchd is unreliable and easy to dismiss); none |
| Upgrades | **`deploy/mac/upgrade.sh`: dump → pull → up** (F2) | Pre-start dump container (part of the sidecar) |

## Decision

### 1. What is backed up

| Item | Backed up? | How |
|---|---|---|
| The database (bookings, import records, planning data) | ✅ | `pg_dump -Fc` monthly and before every upgrade |
| `.env` (DB passwords, `BACKUP_DIR`) | ✅ | Values in my password manager |
| Money Manager exports | — | Money Manager is the source; each monthly CSV can be exported again |
| Container images, compose file | ❌ | From CI and git |

### 2. The dump script

`deploy/mac/backup.sh auto|now`, run on the host as my user:

1. `auto` (launchd, daily at 12:00 and at login): does nothing if a dump younger than **30 days** exists. Otherwise waits
   up to 5 minutes for the database (Docker Desktop starts at login) and dumps. If the database still isn't there,
   it exits without a status change; the age warning covers a job that never gets to run.
2. `now` (upgrade, by hand): always dumps; fails if the database isn't running.
3. `docker compose exec db pg_dump -Fc` into a temp file in `BACKUP_DIR`, then `pg_restore --list` must read it and
   find Flyway's history table. Only then the dump is renamed to `financeflow-<yyyyMMdd-HHmmss>.dump`, with a
   `.sha256` next to it.
4. `status.json` is written (atomically): last run (time, ok, message) and last successful dump (file, time, size,
   checksum). A failed run keeps the previous dump in the status.
5. Retention: all but the newest `BACKUP_KEEP` dumps are deleted, only after the new one is in place.

The folder is created with mode `700`, dumps are `600`. It stays outside iCloud Drive (C-4); FileVault protects it.

### 3. Upgrades

`deploy/mac/upgrade.sh` = `backup.sh now` → `docker compose pull` → `docker compose up -d --remove-orphans`. If the
dump fails, nothing is pulled or restarted. Flyway then migrates on start (ADR-0006).

### 4. Warning in the app

- Compose mounts `BACKUP_DIR` read-only into the app (`/backups`); the app reads only `status.json`
  (`GET /api/system/backup`).
- Banner "Datensicherung prüfen" on every page when: there is no dump yet, the newest dump is older than **35 days**
  (30 + a few days for a Mac that was off), the last run failed, or the status file can't be read.
- The "Mehr" page shows the last dump and the last run.
- Without a dump folder (development) the state is `off` and nothing is shown.

### 5. RPO / RTO

| Failure | RPO (max data loss) | RTO (usable again) |
|---|---|---|
| Mac mini dies or Docker Desktop is reset (S-7.1) | Bookings: **none** (re-import from Money Manager). Planning data: changes since the last dump, ≤ 1 month | One evening: install, restore the dump if the folder survived, else re-import + re-enter planning data |
| My mistake or a bad migration (S-7.3) | Since the last dump (≤ 1 month); 0 for an upgrade | One evening: restore the dump, re-import the months since |
| A dump is broken (S-7.2) | Detected at the next restore (no automatic check); the data itself is re-importable | — |

The dump folder lives on the same disk as the database. A dead disk takes both; then the import (WP-52) is the backup
of the bookings, and Time Machine (if I use it) the backup of the dump folder.

### 6. Restore

By hand, documented in the [runbook](../operations/runbook.md#restore): check the `.sha256`, `pg_restore
--exit-on-error` into an empty database, start the app, compare balances with Money Manager. Once a year, and after
WP-51, one restore test into a fresh compose project.

## Consequences

- **Positive:**
  - Two small shell scripts and one launchd job instead of a sidecar image, SSH forced command, pull job and marker
    file. Nothing to build for arm64.
  - The app still says when backups stopped, without depending on them (the script runs without the app).
  - Upgrades still can't run without a fresh dump.
- **Negative / accepted trade-offs:**
  - **No off-machine copy** and only one dump. Acceptable because Money Manager holds the bookings; planning data could
    lose up to a month.
  - **No automatic restore check.** A broken dump shows up only when I restore. Mitigated by `pg_restore --list` and
    the yearly restore test.
  - The job runs only while I'm signed in (launchd user agent, Docker Desktop at login), same as the app itself.
- **Follow-ups:**
  - WP-51: scripts, plist, compose mount, slim banner, removal of the sidecar and the MacBook pull, runbook,
    backup-flow diagram, S-7.x / QA-7.
  - WP-52: once the import is recurring, "re-import from Money Manager" becomes the documented recovery for bookings.
