# Runbook: install, upgrade, back up, restore

Operations for FinanceFlow on the **Mac mini** (WP-50; before that a Linux home server, WP-32). Decisions behind it: [ADR-0006](../adr/0006-tech-stack.md) (stack, memory budget), [c4-container.md](../diagrams/c4-container.md) (what runs where), [PLAN-2026-12](../work-packages/PLAN-2026-12-mac-mini-and-monthly-import.md) (Q1–Q5), [ADR-0012](../adr/0012-backup-on-the-mac-mini.md) (backups: monthly dump by a script on the Mac, WP-51).

Nothing here is specific to the Mac mini except the macOS settings: the same `compose.yaml` runs on any host with Docker (Linux, or macOS with Docker Desktop), and the app image is built for `linux/amd64` and `linux/arm64` (QA-14).

## What runs

| Service (`compose.yaml`) | What it does | Memory limit |
| --- | --- | --- |
| `app` | Spring Boot: API + web app on `APP_PORT`, plain HTTP in the home network | 280 MB |
| `db` | Own PostgreSQL 18, no port outside the compose network. On first start creates the app role (`deploy/db/init/`). Data in the Docker volume `financeflow_db-data` | — |

Database roles: `POSTGRES_USER` owns the schema (Flyway, dumps). `DB_APP_USER` can read and change rows, nothing else.

Measured on the MacBook (arm64, WP-32, fictional data): app ≤ 245 MiB under 20 parallel clients. WP-50 (arm64 image, empty database): app ~220 MiB after start, PostgreSQL ~47 MiB.

**Where the data lives:** Docker Desktop keeps all volumes inside its own Linux VM, in one disk image under `~/Library/Containers/com.docker.docker/Data/vms/0/data/`. That file is not a backup (a copy of a running VM disk is not consistent, so don't count on Time Machine for it), and "Reset to factory defaults" or uninstalling Docker Desktop deletes it together with the database. The dumps are the backup.

**Dev and production on the same Mac:** production is the compose project `financeflow` (port `APP_PORT`, default 8090), development is `financeflow-dev` (`./start-app.sh`: PostgreSQL on 127.0.0.1:5432, app on 8080, Vite on 5173). They share nothing: own volumes, own networks, different ports.

## First installation

On the Mac mini, as my normal user. Example path `~/Selfhost/financeflow`; any will do.

1. **Docker Desktop** (Q1): install it (Apple Silicon build) and set, under *Settings → General*:
   - **Start Docker Desktop when you sign in to your computer**: on
   - **Use Rosetta for x86_64/amd64 emulation**: does not matter (the images are arm64)

   Under *Settings → Resources* the defaults are plenty (the stack needs well under 1 GB).

2. **Code and config**

   ```sh
   git clone <repo> ~/Selfhost/financeflow && cd ~/Selfhost/financeflow
   cp .env.example .env && chmod 600 .env
   ```

   Fill in `.env`: two different strong passwords, and `BACKUP_DIR` = absolute path of the dump folder (e.g. `/Users/<me>/FinanceFlow-Backup`; no `~`, not inside iCloud Drive). Compose refuses to start without it. Keep `APP_PORT=8090` (8080 belongs to the dev setup). **Store all `.env` values in the password manager now**: without them a restore onto another machine stalls.

3. **Images.** CI builds, tests and publishes the app image on every push to `main`: `ghcr.io/oguzmum/financeflow`, tagged `latest` and `sha-<commit>`, for `linux/amd64` and `linux/arm64` (Docker picks arm64 on the Mac mini by itself). `FINANCEFLOW_VERSION` in `.env` picks the tag. If the GHCR package is private, log in once with a token that has `read:packages`:

   ```sh
   echo <token> | docker login ghcr.io -u <github user> --password-stdin
   ```

   (Without GHCR: build the jar with `./mvnw -B verify` and use `docker compose up -d --build`.)

4. **Start**

   ```sh
   docker compose pull
   docker compose up -d
   docker compose ps                                  # app, db: running (healthy)
   docker image inspect ghcr.io/oguzmum/financeflow:latest --format '{{.Architecture}}'   # arm64
   ```

   Open `http://localhost:8090` on the Mac mini.

5. **Reachable from the phone** (Q2: home network only, no VPN):
   - Address: `http://<name>.local:8090`, with `<name>` from *System Settings → General → Sharing → Local hostname* (e.g. `mac-mini.local`). iPhones resolve `.local` names; if a phone doesn't, give the Mac mini a fixed IP in the router (DHCP reservation) and use `http://<ip>:8090`.
   - **macOS firewall** (*System Settings → Network → Firewall*): if it is on, allow incoming connections for Docker Desktop (*Options… → Docker*: "Allow incoming connections"). macOS asks once on the first connection; say yes.
   - The router forwards nothing from the internet (C-9). No reverse proxy, no TLS. `APP_BIND=127.0.0.1` in `.env` restricts the port to the Mac mini itself.

6. **Monthly dump** (launchd job, see [Backup](#backup)): set it up now, then take the first dump by hand.

7. **Old MacBook stack:** once the Mac mini runs, stop the stack on the MacBook (`docker compose down` in its folder; add `-v` only when its data is definitely not needed any more) and unload its backup pull job (`launchctl bootout gui/$(id -u)/local.financeflow.backup-pull`). The Mac mini starts from scratch (F1): bookings come from the Money Manager import (WP-52), planning data is entered again.

## After a reboot, and while the Mac sleeps

- **Reboot:** containers come back by themselves once I **sign in**: Docker Desktop starts at login and restarts every container with `restart: unless-stopped` that was running before. Before the first login (e.g. after a power cut) the app is down. Automatic login would fix that but is not possible with FileVault on; keep FileVault, sign in once after a reboot.
- **Check after a reboot:** `docker compose ps` in `~/Selfhost/financeflow`, or open the app on the phone.
- **Sleep** (Q5: fine): while the Mac mini sleeps the app is unreachable; nothing is lost, it answers again after waking (open requests from the phone just fail). If it should stay reachable, under *System Settings → Energy*:
  - **Prevent automatic sleeping when the display is off**: on (the display may still turn off)
  - **Wake for network access**: on. It wakes the Mac for Bonjour/network requests, but a phone opening the app is not reliably a wake event, so for "always reachable" the first setting is the one that counts.
- A container stopped by hand with `docker compose stop` stays stopped after a reboot (`unless-stopped`); `docker compose up -d` brings it back.

## Upgrade

```sh
cd ~/Selfhost/financeflow
git pull                                            # compose.yaml and deploy scripts
deploy/mac/upgrade.sh                               # dump → docker compose pull → up -d --remove-orphans
docker compose logs app | grep -i flyway            # "Successfully applied …" or "Schema … is up to date"
```

`upgrade.sh` stops before pulling anything if the dump fails. It pulls the images of `FINANCEFLOW_VERSION` (CI must be green for that commit). To know exactly what runs, pin `FINANCEFLOW_VERSION=sha-<commit>` in `.env` instead of `latest`.

If the new version broke something, roll back: [restore](#restore) the dump `upgrade.sh` just took, then set `FINANCEFLOW_VERSION` to the previous `sha-<commit>` (`git log` shows the commits), `docker compose pull` and `docker compose up -d`.

Coming from the old `compose.yaml` with the backup services: `--remove-orphans` removes the containers `backup` and `backup-prestart`. Add `BACKUP_DIR` to `.env` first (see `.env.example`).

## Backup and restore

[ADR-0012](../adr/0012-backup-on-the-mac-mini.md): **one dump per month**, plus one before every upgrade, in `BACKUP_DIR` on the Mac. Only the newest is kept (`BACKUP_KEEP`, default 1). Money Manager holds the bookings anyway; the dump saves the import history and the planning data entered in FinanceFlow.

| File in `BACKUP_DIR` | What |
| --- | --- |
| `financeflow-<yyyyMMdd-HHmmss>.dump` (+ `.sha256`) | `pg_dump -Fc` of the whole database |
| `status.json` | Last run and last dump; the app reads it (mounted read-only) |
| `.last-dump.json` | Internal: keeps the last good dump in the status when a run fails |

The folder is `700`, dumps `600`. It stays outside iCloud Drive (C-4); FileVault protects it. It lives on the same disk as the database: Time Machine on an external disk is the only copy elsewhere, and that's fine (the dump is a normal file, unlike the Docker VM disk).

### Backup

Set up once (replace `/Users/YOU` in the plist with your home directory and the path of `compose.yaml`):

```sh
cd ~/Selfhost/financeflow
cp deploy/mac/local.financeflow.backup.plist ~/Library/LaunchAgents/
open -e ~/Library/LaunchAgents/local.financeflow.backup.plist    # fix the paths
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/local.financeflow.backup.plist
deploy/mac/backup.sh now                            # first dump right away
```

- launchd starts `backup.sh auto` **daily at 12:00 and at login**. It dumps only if the newest dump is older than **30 days**; asleep at noon → runs on wake; switched off → next login. At login it waits up to 5 minutes for Docker Desktop.
- **Warning in the app** ("Datensicherung prüfen" on every page) when there is no dump yet, the newest is older than **35 days**, or the last run failed. Details under *Mehr → Datensicherung*.
- Log: `~/Library/Logs/financeflow-backup.log`. Job state: `launchctl print gui/$(id -u)/local.financeflow.backup`.
- A dump by hand at any time: `deploy/mac/backup.sh now`.
- Moving `BACKUP_DIR`: change `.env`, move the files, `docker compose up -d` (new mount).

### Restore

Into an **empty** database (fresh machine, or after deleting the volume). `--exit-on-error` makes a broken dump fail loudly instead of half-restoring. `B` = your `BACKUP_DIR`.

```sh
cd ~/Selfhost/financeflow
B=/Users/YOU/FinanceFlow-Backup
(cd "$B" && shasum -a 256 -c financeflow-<date>.dump.sha256)   # must say OK
docker compose down -v                              # only if the current database is to be thrown away!
docker compose up -d --wait db                      # empty volume: creates the app role
docker compose exec -T db sh -c 'pg_restore --exit-on-error -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
  < "$B/financeflow-<date>.dump"
docker compose up -d
docker compose logs app | grep -i flyway            # "Schema … is up to date" (the dump contains its history)
```

Then compare the account balances in the app with Money Manager, and import the months since the dump (WP-52).

**Onto a fresh machine** (Mac mini lost, or moving hosts: QA-14, S-14.1): any machine with Docker (Linux, or a Mac with Docker Desktop): [first installation](#first-installation) steps 1–3 with the `.env` from the password manager (same role names and passwords), then the restore above. Use the `FINANCEFLOW_VERSION` of the dump's era if `latest` is newer than the schema should be. Target: usable again within one evening. If no dump is left: install from scratch, import the full Money Manager history again (WP-52) and re-enter the planning data.

**Once a year:** restore the current dump into a separate compose project (`docker compose -p ff-restore-test …` with its own `APP_PORT`) and look at it. There is no automatic restore check (Q8).

### Restore tests

| Date | What | Result |
| --- | --- | --- |
| 2026-11-17 | WP-32, sidecar procedure B (fresh compose project) and A (`--replace`) on the MacBook with fictional data | Values equal the recorded ones, 23 s from empty volume to running app. Procedure retired with the sidecar (WP-50/51) |
| 2026-12-06 | WP-50, on the MacBook (arm64, Docker Desktop, image built from the multi-arch Dockerfile): separate compose project, one account created, manual dump as above, `down -v`, restore into the empty volume | Restore 0.3 s, Flyway "up to date" (version 14), account back, app role writes (new account got id 2) |
| 2026-12-06 | WP-51, on the MacBook (separate compose project, fictional data): `backup.sh now`, `.sha256` check, `down -v`, restore as above | Restore 0.3 s, Flyway "up to date", accounts back, app role writes; banner `ok` with the new status file |
| _open_ | Fresh installation on the Mac mini, reboot, app back after login, phone reaches it (WP-50); launchd job runs there (WP-51) | My hands on the Mac mini |
