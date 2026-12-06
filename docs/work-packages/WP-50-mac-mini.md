# WP-50: Run on the Mac mini

|                |                                                                                       |
| -------------- | ------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                     |
| **Status**     | in progress                                                                           |
| **Depends on** | — (replaces the host of [WP-32](WP-32-production-deployment.md))                     |

## Goal

FinanceFlow runs on the Mac mini (Apple Silicon, arm64), which is now my main work machine **and** the host. It starts by itself after a reboot/login and is reachable from my phone in the home network. Plan and decisions: [PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md) (Q1–Q5, F1).

## Definition of done

- [x] CI builds the app image for `linux/amd64` **and** `linux/arm64` (one multi-arch manifest on GHCR), Q4
- [x] Container runtime chosen and documented: **Docker Desktop**, "start when you sign in" on (Q1); `restart: unless-stopped` brings the containers back after login
- [x] `compose.yaml` without the backup services (`backup`, `backup-prestart`; the rest of the sidecar goes in WP-51); DB data volume and `.env` documented for macOS
- [x] Sleep/energy settings documented: unreachable while asleep is fine (Q5); what to set if it should stay reachable
- [x] Data from the old server: none, start from scratch (F1); runbook says how to stop the MacBook stack
- [x] Runbook rewritten for the Mac mini (first installation, reboot/sleep, upgrade, manual dump/restore until WP-51); C4 container diagram updated; QA-14 / C-1 / C-8 / C-9 checked
- [ ] Verified on the Mac mini: fresh installation, reboot, app comes back after login, phone reaches it (my hands)

## Out of scope

- Auth (WP-14 stays deferred), TLS/reverse proxy, VPN or other remote access (Q2)
- Automated backups, upgrade script, slim backup warning, deleting the sidecar code: [WP-51](PLAN-2026-12-mac-mini-and-monthly-import.md#wp-51-simple-backups-on-the-mac-mini)

## Log

- 2026-12-06: Implemented.
  - **Image:** `Dockerfile` extraction stage runs on `$BUILDPLATFORM` (the jar is platform-independent), so only the small runtime stage is per platform. CI: QEMU + own buildx builder (`use: false`, so the plain `docker build` of the backup image still lands in the local store); builds amd64+arm64, loads amd64 for the existing smoke test and arm64 for a check under QEMU (architecture, `java -version`, loader present; a full Spring Boot start under emulation takes minutes, the real arm64 run is the Mac mini). On `main` one `buildx --push` with both platforms from the cache. The backup image stays amd64 until WP-51 deletes it.
  - **Compose:** `backup` and `backup-prestart` removed, the app waits for `db` healthy instead. No `BACKUP_DIR` mount and no `BACKUP_STATUS_DIR` → the backup banner is `off` until WP-51 brings the status file back. `BACKUP_*` removed from `.env.example`. Default `APP_PORT` now **8090**: dev (`./start-app.sh`, 8080/5173/5432) runs on the same Mac; project names (`financeflow` / `financeflow-dev`) and volumes are separate. Comments say "home network, no VPN" (Q2).
  - **Runbook:** Mac mini only. Docker Desktop settings, `~/Selfhost/financeflow`, `.local` address or DHCP reservation, macOS firewall, where the volume lives (inside Docker Desktop's VM disk: not a backup), reboot needs a login (FileVault, no auto login), sleep settings, upgrade with `--remove-orphans` for the old backup containers, manual `pg_dump`/`pg_restore` until WP-51.
  - **Docs:** C4 container + deployment view (Mac mini, dump script as WP-51 target), C-1/C-8/C-9 in the requirements. QA-14 holds: same compose file on any Docker host, images for both architectures.
  - **Tested on the MacBook** (arm64, Docker Desktop 29.6): multi-arch build of the Dockerfile; separate compose project from the new `compose.yaml` with the arm64 image: app healthy, `/api/system/info`, SPA, `/api/system/backup` = `off`; app ~220 MiB, PostgreSQL ~47 MiB. Manual dump → `down -v` → restore into the empty volume: 0.3 s, Flyway "up to date", data back, app role writes. amd64 variant starts under emulation.
  - **Open for me:** push to `main` (CI publishes the arm64 image), then install on the Mac mini following the runbook, reboot once, open from the phone.
