# WP-32: Deployment & backups

|                |                                                                                                     |
| -------------- | --------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                            |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                   |
| **Status**     | done                                                                                                       |
| **Depends on** | [WP-15](WP-15-adr-backup.md), [WP-27](WP-27-backend-crud-auth.md), [WP-28](WP-28-frontend-shell.md) |

## Goal

Run FinanceFlow on the home server against the existing Postgres, with backups.

## Definition of done

- [x] Deployment-agnostic container image(s), all config via env vars; `docker-compose.yml` as _one_ example deployment (works with an external or a bundled Postgres)
- [x] Exposure: LAN/VPN only (C-9). Reverse proxy / TLS only if needed on the LAN; nothing reachable from the internet
- [x] Backup job per WP-15, and a **restore test performed and documented** (locally with fictional data; on real hardware in WP-33)
- [x] Upgrade procedure documented
- [x] Restore onto a fresh machine documented: moving hosts takes one evening (QA-14)
- [x] Running on the home server, MacBook pull job installed (my hands on the server and the Mac, following the runbook)

## Log

- 2026-11-17: Built and tested locally. Runbook: [docs/operations/runbook.md](../operations/runbook.md).
  - **DB roles:** Flyway and backups use the owner role (`POSTGRES_USER`), the app its own role (`DB_APP_USER`): rows only, no DDL. Created on the first start of the bundled PostgreSQL (`deploy/db/init/10-app-role.sh` → `deploy/db/app-role.sql`, default privileges for everything Flyway creates later). For an external PostgreSQL the same SQL by hand.
  - **Backup sidecar** (`deploy/backup/`, own image on the same `postgres:18.6-alpine`): ADR-0007 §2–§3 as decided. Snapshot session in a `REPEATABLE READ` transaction records row counts per table and the sum of all balances (`account_movement`), `pg_dump -Fc --snapshot` dumps exactly that snapshot, a throwaway PostgreSQL in the container restores it and recomputes, `diff` decides. Each dump gets `.sha256` and `.expected`. Retention 30 daily, 12 monthly (hard link of the first daily of a month), 5 pre-start, 10 manual. `status.json` + `.last-verified`. Scheduler is a shell loop (no cron daemon, catches up a missed night after a restart).
  - **Pre-start dump:** one-shot service `backup-prestart`; the app `depends_on` it with `service_completed_successfully`. Every `docker compose up` (so every upgrade) dumps and checks first; a failure keeps the app stopped (seen in the test: see memory below). Not on a plain Docker restart after a reboot, which can't change the schema.
  - **App:** `GET /api/system/backup` (contract + `BackupStatusReader`) reads `status.json` and the Mac's `last-offsite-copy`; warnings for verified dump > 26 h, failed run, Mac copy > 3 days, unreadable files. Banner on every page, details on the "Mehr" page. `off` without `BACKUP_STATUS_DIR` (development).
  - **Off-machine copy:** `deploy/server/financeflow-backup-ssh` as forced command (`restrict,command=…`): only `status`, `fetch <dump name>[.sha256|.expected]`, `mark <UTC time> <dump>`, names validated. `deploy/mac/pull-backup.sh` (plutil, shasum, no extra tools) + launchd plist, every 2 h, keeps one copy in `~/FinanceFlow-Backup`, atomic renames, notification on failure.
  - **Memory:** app limit stays 280 MB (at 250 MB it peaked at 244 MiB under load: too tight), sidecar 50 MB. A 40 MB sidecar failed: `initdb` probes up to 128 MB of shared memory; now gets small settings itself. Measured: app ≤ 245 MiB (20 parallel clients, 6,000 requests incl. reports), sidecar ≤ 25 MiB for a few seconds, ~1 MiB idle. Usage within the 300 MB budget; the limits add up to 330 MB.
  - **Tests:** 8 unit tests for the status rules, endpoint test, 2 frontend tests for banner and details; shellcheck (BusyBox dialect for the sidecar) and the sidecar image build in CI. End to end with two compose projects on the MacBook (fictional data): pre-start + daily dump, writes as the app role and DDL refused, SSH filter refuses everything else, Mac pull + marker (banner `ok`), restore onto an empty instance in 23 s with identical accounts and bookings, in-place rollback with `--replace`. Details in the runbook's restore test table.
  - Fixed on the way: `off` in the contract's enum was read as YAML 1.1 `false`; quoted.
  - **Open for me:** install on the home server and the Mac following the runbook; then WP-33 does the restore onto a second real machine with real data. Re-measure memory there.
- 2026-11-18: Mac pull job changed from every 2 h to once a day at 20:00 (`StartCalendarInterval`). The banner still allows 3 days, so a few missed evenings don't trigger it.
- 2026-11-18: Favicon added (`frontend/public/`: `favicon.svg`, `favicon.ico` 16/32/48, `apple-touch-icon.png`), so the 404 in the console is gone. Unrelated to WP-32, noted here because it was found here.
- 2026-11-18: Installed on the home server following the runbook, everything running. Done.
