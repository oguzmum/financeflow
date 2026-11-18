# Runbook: deploy, back up, upgrade, restore

Operations for FinanceFlow (WP-32). Decisions behind it: [ADR-0006](../adr/0006-tech-stack.md) (stack, memory budget), [ADR-0007](../adr/0007-backup-and-restore.md) (backups), [c4-container.md](../diagrams/c4-container.md) (what runs where). Everything below works on any Linux host with Docker; nothing is specific to today's home server (QA-14).

## What runs

| Service (`compose.yaml`) | What it does | Memory limit |
| --- | --- | --- |
| `app` | Spring Boot: API + web app on `APP_PORT`, plain HTTP on the LAN. Reads `status.json` and the Mac's marker from `BACKUP_DIR` (read-only) for the backup banner | 280 MB |
| `db` | Own PostgreSQL 18, no port outside the compose network. On first start creates the app role (`deploy/db/init/`) | — |
| `backup-prestart` | One dump + restore check, then exits. Runs on every `docker compose up`; the app starts only if it succeeds | 50 MB |
| `backup` | Daily dump + restore check at `BACKUP_TIME`, retention, `status.json` | 50 MB |

Database roles: `POSTGRES_USER` owns the schema (Flyway, backups). `DB_APP_USER` can read and change rows, nothing else.

Files in `BACKUP_DIR`: `daily-YYYYMMDD-HHMMSS.dump` (30), `monthly-YYYY-MM.dump` (12), `prestart-….dump` (5), `manual-….dump` (10), each with `.sha256` and `.expected` (the values recorded with the dump), plus `status.json`, `.last-verified` and `last-offsite-copy` (written by the Mac). A dump that failed its check is kept as `….dump.unverified` for 30 days and is never offered as a copy.

Measured on the MacBook (arm64, WP-32, fictional data): app ≤ 245 MiB under 20 parallel clients, sidecar ~1 MiB idle and ≤ 25 MiB during the few seconds of the check. Together within the 300 MB budget of ADR-0006. Re-measure on the server with real data after the cutover (WP-33).

## First installation

On the server, as a user in the `docker` group. Example paths; any will do.

1. **Code and config**

   ```sh
   git clone <repo> /srv/financeflow && cd /srv/financeflow
   cp .env.example .env && chmod 600 .env
   ```

   Fill in `.env`: two different strong passwords, `BACKUP_DIR` as an absolute path (e.g. `/srv/financeflow/backups`), `BACKUP_UID`/`BACKUP_GID` (see step 4). **Store all `.env` values in the password manager now** — without them a restore onto another machine stalls.

2. **Images.** CI builds, tests and publishes both images on every push to `main`: `ghcr.io/oguzmum/financeflow` (app) and `ghcr.io/oguzmum/financeflow-backup` (sidecar), tagged `latest` and `sha-<commit>` (linux/amd64). `FINANCEFLOW_VERSION` in `.env` picks the tag. If the GHCR packages are private, log in once with a token that has `read:packages`:

   ```sh
   echo <token> | docker login ghcr.io -u <github user> --password-stdin
   ```

   (Without GHCR: build the jar with `./mvnw -B verify`, copy it to `target/` and use `docker compose up -d --build`.)

3. **Dump directory**

   ```sh
   sudo mkdir -p /srv/financeflow/backups
   ```

   Ownership is set in step 4 together with the Mac's user.

4. **Restricted user for the MacBook** (ADR-0007 §4): it may read dumps and write one marker file, nothing else.

   ```sh
   sudo adduser --system --group --shell /bin/sh ffbackup
   # 2775: ffbackup writes its marker; the app container (another uid) must read status.json. The dumps themselves
   # are written 640 (owner BACKUP_UID, group BACKUP_GID), so only ffbackup can read them.
   sudo chown ffbackup:ffbackup /srv/financeflow/backups && sudo chmod 2775 /srv/financeflow/backups
   id ffbackup                                        # → put uid/gid into BACKUP_UID / BACKUP_GID in .env
   sudo install -m 755 deploy/server/financeflow-backup-ssh /usr/local/bin/financeflow-backup-ssh
   ```

   The Mac's public key goes into `~ffbackup/.ssh/authorized_keys` (see [MacBook copy](#macbook-copy)).

5. **Start**

   ```sh
   docker compose pull
   docker compose up -d
   docker compose ps                                  # backup-prestart: Exited (0); app, db, backup: running
   docker compose logs backup-prestart                # "done: prestart-….dump (… bytes, verified)"
   ```

   Open `http://<server>:<APP_PORT>`. Until the Mac has pulled a copy, the app shows "Datensicherung prüfen: Es gibt noch keine Kopie auf dem MacBook." That is correct.

6. **Exposure (C-9):** the port is reachable on the LAN only; the router forwards nothing. Remote access via the router's WireGuard VPN. No reverse proxy and no TLS for the MVP (c4-container.md). `APP_BIND=127.0.0.1` restricts the port to the host itself.

### External PostgreSQL instead of the bundled one

Set `DB_HOST`/`DB_PORT` in `.env`, run `deploy/db/app-role.sql` once as the owner role in the FinanceFlow database (`psql -v app_user=… -v app_password=… -f deploy/db/app-role.sql`), and start without the bundled database: `docker compose up -d --scale db=0`. Backups work the same; the sidecar must use the same PostgreSQL major version as the server (`POSTGRES_IMAGE` build arg in `deploy/backup/Dockerfile`).

## MacBook copy

The Mac pulls the newest verified dump, checks its SHA-256, keeps only that one, and writes `last-offsite-copy` on the server. Once:

```sh
ssh-keygen -t ed25519 -f ~/.ssh/financeflow-backup -N "" -C "financeflow backup pull"
cat ~/.ssh/financeflow-backup.pub                   # → server, see below
```

On the server, one line in `~ffbackup/.ssh/authorized_keys` (directory `700`, file `600`, owned by `ffbackup`):

```
restrict,command="/usr/local/bin/financeflow-backup-ssh /srv/financeflow/backups" ssh-ed25519 AAAA… financeflow backup pull
```

On the Mac:

```sh
# ~/.ssh/config
Host financeflow-backup
    HostName <server>
    User ffbackup
    IdentityFile ~/.ssh/financeflow-backup
    IdentitiesOnly yes

mkdir -p ~/.config/financeflow ~/.local/bin
echo 'FF_SSH_HOST=financeflow-backup' > ~/.config/financeflow/backup-pull.env
install -m 755 deploy/mac/pull-backup.sh ~/.local/bin/financeflow-pull-backup.sh
ssh financeflow-backup status                      # prints status.json; anything else is refused
~/.local/bin/financeflow-pull-backup.sh            # first copy into ~/FinanceFlow-Backup

sed "s|/Users/YOU|$HOME|g" deploy/mac/local.financeflow.backup-pull.plist > ~/Library/LaunchAgents/local.financeflow.backup-pull.plist
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/local.financeflow.backup-pull.plist
```

The job runs once a day at 20:00 (change `Hour`/`Minute` in the plist, then `launchctl bootout` and `bootstrap` again). If the Mac is asleep at that time, it runs on wake; if it is shut down, that day is skipped. Away from home it just logs "server not reachable". Run it by hand any time with `~/.local/bin/financeflow-pull-backup.sh`. Log: `~/Library/Logs/financeflow-backup-pull.log`. Failures also show a macOS notification. `~/FinanceFlow-Backup` is outside iCloud Drive (C-4) and protected by FileVault; keep it that way.

## Daily operation

- **Banner "Datensicherung prüfen"** on every page: the last verified dump is older than 26 h, the last run failed, or the Mac's copy is older than 3 days. Details on the "Mehr" page. Then: `docker compose logs backup`, `cat $BACKUP_DIR/status.json`, or the Mac's log.
- **Dump now** (before something risky): `docker compose exec backup /opt/financeflow-backup/entrypoint.sh now`
- **Check an existing dump again:** `docker compose exec backup /opt/financeflow-backup/entrypoint.sh check /backups/<file>.dump`
- A reboot restarts the containers without a pre-start dump (`backup-prestart` runs on `docker compose up` only). That is fine: the image and with it the schema did not change.

## Upgrade

```sh
git pull                                            # compose.yaml and deploy scripts
docker compose pull                                 # images of FINANCEFLOW_VERSION (CI must be green for that commit)
docker compose up -d
```

To know exactly what runs, pin `FINANCEFLOW_VERSION=sha-<commit>` in `.env` instead of `latest`.

`up` runs `backup-prestart` first: a dump + restore check of the database **before** the new app version (and its Flyway migrations) starts. If the dump fails, the app stays stopped — fix the backup first (`docker compose logs backup-prestart`). Afterwards check the app and `docker compose logs app | grep -i flyway`.

If the new version broke something, roll back: [restore in place](#a-restore-in-place-mistake-or-bad-migration) from the newest `prestart-….dump` taken **before** the upgrade, then set `FINANCEFLOW_VERSION` to the previous `sha-<commit>` (`git log` shows the commits), `docker compose pull` and `docker compose up -d`.

## Restore

### A. Restore in place (mistake or bad migration)

Pick the dump from before the problem (`ls -l $BACKUP_DIR`, `status.json`). Then:

```sh
docker compose stop app
docker compose run --rm backup restore /backups/<file>.dump --replace
docker compose up -d
```

`restore` checks the `.sha256`, drops and restores the schema, and compares the result with the `.expected` values recorded with the dump. Without `--replace` it refuses a database that has tables. The `up` takes a fresh pre-start dump of the restored state.

### B. Onto a fresh machine (server lost, or moving hosts: QA-14, S-14.1)

Target: usable again within one evening (≤ 3 h hands-on).

1. Any machine with Docker: clone the repo, create `.env` from the password manager (same role names and passwords), create `BACKUP_DIR`.
2. Put the dump into `BACKUP_DIR`, with its `.sha256` and `.expected`. From the Mac: `~/FinanceFlow-Backup/financeflow-latest.dump*`. From an old server disk: the newest `daily-…` file listed in its `status.json` under `lastVerified`.
3. Pull the images (see [First installation](#first-installation), step 2): `docker compose pull`. Use the `FINANCEFLOW_VERSION` of the dump's era if `latest` is newer than the schema should be.
4. Start only the database (creates the app role on the empty volume), restore, start everything:

   ```sh
   docker compose up -d db
   docker compose run --rm backup restore /backups/financeflow-latest.dump
   docker compose up -d
   ```

5. Check: the restore prints the compared values (row counts, sum of all balances). In the app, compare account balances with the bank. Flyway logs "Schema is up to date" (the dump contains its history).
6. Set up the [MacBook copy](#macbook-copy) for the new host (new host key, `HostName`).

### Restore tests

| Date | What | Result |
| --- | --- | --- |
| 2026-11-17 | WP-32, on the MacBook with fictional data: stack A with accounts, sub-account, transfers, an edited booking, a balance correction. Mac pull through `pull-backup.sh` and the forced command (ssh replaced by a local stub), then procedure B into a separate compose project with an empty volume and the same `.env` values | Checksum ok, restored values equal the recorded ones (5 bookings, 1 history row, balance sum 2.801,60 €), `/api/accounts` and `/api/bookings` identical to stack A, Flyway "up to date", app writes as `financeflow_app`. 23 s from empty volume to running app |
| 2026-11-17 | Procedure A on stack A: deleted a booking, restored the last pre-start dump with `--replace` | Refused without `--replace`; with it, values matched, the deleted booking was back, writes work |
| _open_ | Procedure B on a second real machine from the MacBook copy with real data | Before the cutover (WP-33), then once a year (ADR-0007) |
