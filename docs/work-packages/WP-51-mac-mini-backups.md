# WP-51: Simple backups on the Mac mini

|                |                                                                                       |
| -------------- | ------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                     |
| **Status**     | in progress                                                                           |
| **Depends on** | [WP-50](WP-50-mac-mini.md) (replaces the backups of [WP-32](WP-32-production-deployment.md)) |

## Goal

A monthly dump of the database on the Mac mini, without the sidecar container and without the MacBook pull. Only a slim warning in the app if the dump is too old or the last run failed. Simple enough that it just runs. Plan and decisions: [PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md) (Q6–Q10, F2, F3).

## Definition of done

- [x] [ADR-0012](../adr/0012-backup-on-the-mac-mini.md) "Backup on the Mac mini" (supersedes ADR-0007): what, where, how often, how long kept, how restored
- [x] `deploy/mac/backup.sh auto|now`: `pg_dump -Fc` via `docker compose exec db` into `BACKUP_DIR` (Q6), `.sha256`, `status.json` for the app, retention `BACKUP_KEEP` (default 1, F3); `auto` dumps only if the newest dump is older than 30 days
- [x] launchd job `deploy/mac/local.financeflow.backup.plist`: daily 12:00 + at login (a sleeping or switched-off Mac catches up)
- [x] `deploy/mac/upgrade.sh` = dump → `docker compose pull` → `docker compose up -d --remove-orphans` (F2)
- [x] **Removed:** `deploy/backup/*` (sidecar image), `deploy/server/financeflow-backup-ssh`, `deploy/mac/pull-backup.sh` + plist, CI step and push of the backup image; offsite marker and "verified" fields in `BackupStatusReader`, `openapi.yaml`, banner and "Mehr" page (Q9); tests adjusted
- [x] Compose: `BACKUP_DIR` (required) mounted read-only into the app as `/backups`
- [x] Docs: ADR index, runbook "Upgrade" + "Backup and restore", backup-flow diagram replaced, C4 context/container, S-7.x and QA-7, README
- [x] Verified (MacBook, separate compose project): dump, `auto` skip, retention, failure status, banner via the API, restore of a script dump into a fresh volume
- [ ] Verified on the Mac mini: launchd job loaded and ran once (my hands, with the WP-50 installation)

## Decisions

| # | Question | Decision |
| --- | --- | --- |
| Q6 | Where | Folder on the Mac, `BACKUP_DIR` |
| Q7 | How often | One dump per month |
| Q8 | Check | Dump + checksum, no automatic restore check; `pg_restore --list` as a cheap plausibility check |
| Q9 | Alerting | Slim banner in the app, no macOS notification |
| F2 | Upgrade | `upgrade.sh`: dump → pull → up |
| F3 | Retention | Only the latest dump (`BACKUP_KEEP=1`) |
| — | Thresholds (mine) | `auto` dumps when the newest dump is > 30 days old; the app warns at > 35 days |

## Out of scope

- Cloud backup (C-4 stays), point-in-time recovery, a copy on a second machine.
- Re-importing from Money Manager as the recovery path for bookings: comes with [WP-52](PLAN-2026-12-mac-mini-and-monthly-import.md#wp-52-recurring-money-manager-import).

## Log

- 2026-12-06: Implemented.
  - **Script:** `backup.sh` runs on the host and reads `BACKUP_DIR`/`BACKUP_KEEP` from the environment or the `.env` next to `compose.yaml` (no sourcing of `.env`). Dump into a temp file inside `BACKUP_DIR`, `pg_restore --list` must find `flyway_schema_history` (catches an empty or unmigrated database), then rename. `status.json` v2 (`lastRun`, `lastDump`); `.last-dump.json` carries the last good dump over a failed run. Times in UTC (`…Z`). Two runs in the same second wait instead of overwriting (found in the test). `auto` uses `find -mtime -30` on the dump files, waits up to 5 min for the DB and then exits quietly (the 35-day warning covers a job that never runs). PATH set for launchd (Docker Desktop's CLI locations).
  - **Compose:** `BACKUP_DIR` is required (`${BACKUP_DIR:?…}`): forgetting it fails at `up` instead of silently showing no banner. The app always gets `BACKUP_STATUS_DIR=/backups`.
  - **App:** `BackupStatusReader` reads only `status.json`; warns on no dump, dump > 35 days, failed run, unreadable file. API fields now `lastDumpAt`, `lastDumpFile`, `lastRunAt`, `lastRunOk` (`lastVerified*`, `offsiteCopyAt` gone). "Mehr" shows "Letzte Sicherung" and "Letzter Lauf".
  - **Removed:** `deploy/backup/` (8 files), `deploy/server/financeflow-backup-ssh`, `deploy/mac/pull-backup.sh` + plist, backup image in CI (build, push, `BACKUP_IMAGE`). shellcheck now covers `deploy/mac/*.sh`. ADR-0006 still mentions the sidecar; ADRs stay immutable, ADR-0012 supersedes ADR-0007.
  - **Tested on the MacBook** (separate compose project `ff-wp51-test`, image built from this tree, own `BACKUP_DIR`): empty DB → `now` fails ("keine Flyway-Historie"), banner shows both warnings; after the app migrated: dump ok (~105 kB), banner `ok`; `auto` skips a fresh dump and dumps after `touch` to 66 days old; retention keeps 1 (and 2 with `BACKUP_KEEP=2`); DB stopped → status `ok: false`, last dump kept, banner shows the error; `upgrade.sh` stops before `pull` when the dump fails; `.sha256` OK, `down -v`, restore into the empty volume 0.3 s, Flyway "up to date", both accounts back, app role writes. shellcheck, `plutil -lint`, `./mvnw verify`, frontend tests green. Not run: `upgrade.sh` through to `pull` (local image, no registry), `auto` waiting the full 5 minutes.
  - **Open for me:** on the Mac mini: `BACKUP_DIR` in `.env`, plist paths, `launchctl bootstrap`, first `backup.sh now`; check the log after the next noon.
