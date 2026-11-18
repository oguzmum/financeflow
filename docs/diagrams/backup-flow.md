# Flow: backups

> **What this shows:** how a dump is made, checked, copied to the MacBook and reported in the app ([ADR-0007](../adr/0007-backup-and-restore.md), WP-32).
> **What it omits:** retention, file names, the restore procedure. See the [runbook](../operations/runbook.md).
> **Status:** WP-32, 2026-11-18.

```mermaid
flowchart LR
    subgraph server["Home server (Docker Compose)"]
        db[(PostgreSQL)]
        sidecar["Backup sidecar<br/>before every compose up + daily 02:30"]
        check["Restore check<br/>throwaway PostgreSQL,<br/>compare row counts + balances"]
        dir[/"BACKUP_DIR<br/>dumps + status.json"/]
        ssh["SSH forced command<br/>status · fetch · mark"]
        app["App"]
    end

    subgraph mac["MacBook"]
        job["launchd, daily 20:00<br/>pull-backup.sh"]
        copy[/"~/FinanceFlow-Backup<br/>newest verified dump"/]
    end

    db -- "pg_dump" --> sidecar
    sidecar --> check
    check -- "ok / failed" --> dir
    job -- "user ffbackup" --> ssh
    ssh -- "read" --> dir
    ssh -- "dump + SHA-256" --> job
    job --> copy
    job -. "mark: last-offsite-copy" .-> ssh
    dir -- "status.json + marker" --> app
    app -- "banner if dump > 26 h,<br/>run failed or Mac copy > 3 days" --> user((Me))
```
