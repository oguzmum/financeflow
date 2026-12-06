# Flow: backups

> **What this shows:** how the monthly dump is made on the Mac mini and reported in the app ([ADR-0012](../adr/0012-backup-on-the-mac-mini.md), WP-51).
> **What it omits:** file names, the restore procedure. See the [runbook](../operations/runbook.md#backup-and-restore).
> **Status:** WP-51, 2026-12-06. Replaces the sidecar + MacBook pull flow of WP-32 (ADR-0007).

```mermaid
flowchart LR
    subgraph mini["Mac mini"]
        launchd["launchd<br/>daily 12:00 + at login"]
        upgrade["upgrade.sh<br/>before pull + up"]
        script["backup.sh<br/>auto: only if newest dump > 30 days<br/>now: always"]
        subgraph docker["Docker Desktop (compose project financeflow)"]
            db[(PostgreSQL)]
            app["App"]
        end
        dir[/"BACKUP_DIR<br/>latest dump + .sha256<br/>status.json"/]
    end

    launchd -- "auto" --> script
    upgrade -- "now" --> script
    script -- "docker compose exec db<br/>pg_dump -Fc, pg_restore --list" --> db
    script -- "dump, checksum, status;<br/>delete older dumps" --> dir
    dir -- "status.json (read-only mount)" --> app
    app -- "banner if no dump, dump > 35 days<br/>or last run failed" --> user((Me))
```
