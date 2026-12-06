# C4 level 2: Containers

> **What this shows:** the runtime building blocks of FinanceFlow (things that run or store data), their technology and how they talk. Plus a small deployment view (where they run).
> **What it omits:** modules inside the app (ADR-0005; Spring Modulith can generate that component view later), tables (er-mvp), the exact backup mechanics ([backup-flow](backup-flow.md)).
> **Status:** WP-13, 2026-11-10. Decisions: ADR-0005, ADR-0006, S-7.x. **Updated WP-50, 2026-12-06:** Mac mini instead of the home server, backup sidecar and MacBook pull removed. **WP-51:** dump script on the host ([ADR-0012](../adr/0012-backup-on-the-mac-mini.md)).

## Containers

```mermaid
flowchart TB
    me["<b>Me</b><br/>[Person]<br/>Phone and laptop browser"]

    subgraph ff["FinanceFlow [Software system]"]
        direction TB
        spa["<b>Web frontend</b><br/>[Container: React + TypeScript SPA, runs in the browser]<br/>Capture, lists, reports, import wizard"]
        app["<b>App</b><br/>[Container: Java, Spring Boot]<br/>Serves the SPA and the JSON API.<br/>Modules: ledger, reporting, export, migration, planning, portfolio, shared"]
        db[("<b>Database</b><br/>[Container: PostgreSQL 18, own instance]<br/>Accounts, categories, bookings, plans")]
        backup["<b>Dump script</b><br/>[launchd job on the host]<br/>Monthly pg_dump, status file"]
        dumps[("<b>Dump folder</b><br/>[Host directory]<br/>Latest dump, backup status")]
    end

    me -- "Opens the app<br/>[HTTP, home network]" --> app
    app -- "Delivers static files" --> spa
    spa -- "Calls<br/>[JSON/HTTP, OpenAPI contract]" --> app
    app -- "Reads/writes<br/>[SQL via jOOQ; app role]" --> db
    app -- "Migrates schema at start<br/>[Flyway, owner role]" --> db
    backup -- "Dumps monthly<br/>[docker compose exec db pg_dump]" --> db
    backup -- "Writes dump + status" --> dumps
    app -. "Reads status.json<br/>[read-only bind mount]" .-> dumps

    classDef person fill:#08427b,stroke:#052e56,color:#fff
    classDef container fill:#438dd5,stroke:#2e6295,color:#fff
    classDef store fill:#438dd5,stroke:#2e6295,color:#fff
    class me person
    class spa,app,backup container
    class db,dumps store
```

| Container | Technology | Responsibility | Decided in |
|---|---|---|---|
| Web frontend | React, TypeScript, Vite, TanStack Query, Recharts | All UI. Talks only to the app's JSON API | ADR-0006 |
| App | Java LTS, Spring Boot, jOOQ, Flyway, Spring Modulith | API, domain rules, reports, export, migration; serves the SPA's static files | ADR-0005, ADR-0006 |
| Database | PostgreSQL ≥ 15, **own instance** in FinanceFlow's compose file (an external instance also works via env, C-2) | The data. Enforces the invariants from er-mvp | ADR-0006, WP-13 |
| Dump script | `deploy/mac/backup.sh` + launchd on the host | Monthly `pg_dump`, checksum, status file. Independent of the app (QA-7) | ADR-0012 (replaces the sidecar of ADR-0007) |
| Dump folder | Host directory, `BACKUP_DIR` | Latest dump and backup status | ADR-0012 |

Notes:

- **One app container** serves both the SPA and the API (ADR-0006), so there's no separate web server.
- **Memory budget** (ADR-0006): app ≤ 300 MB (limit 280 MB). The own PostgreSQL instance comes on top (roughly 50–150 MB).
- **The app reads backup status** to warn when the last dump is too old or the last run failed (ADR-0012 §4, slim version of the WP-32 banner). There is no off-machine copy any more (Q9, F3).
- **Why an own PostgreSQL** instead of the existing shared container: isolation from other services' failures and upgrades, backups and app move as one unit (QA-7, QA-14). Costs ~50–150 MB of RAM.

## Deployment (Mac mini, WP-50)

```mermaid
flowchart LR
    phone["Phone / laptop<br/>[browser]"]

    subgraph mini["Mac mini [macOS, Apple Silicon; also my work machine]"]
        direction TB
        subgraph dd["Docker Desktop [Linux VM, starts at login]"]
            subgraph compose["Compose project financeflow"]
                app["App container (linux/arm64)<br/>APP_PORT exposed, plain HTTP"]
                db[("PostgreSQL container<br/>no exposed port")]
            end
            dev["Compose project financeflow-dev<br/>(development, own volume and ports)"]
        end
        job["Dump script<br/>[launchd, deploy/mac/backup.sh]"]
        dumps[("Dump folder<br/>BACKUP_DIR")]
    end

    phone -- "Home network, http://&lt;name&gt;.local:APP_PORT" --> app
    app --> db
    job -- "docker compose exec db pg_dump" --> db
    job --> dumps
    app -. "status.json, read-only" .-> dumps
```

- **Home network only** (C-9, WP-50 Q2): no VPN, no port forwarding, no reverse proxy, plain HTTP. Passkeys (WP-14, P2) would need HTTPS, so revisit then.
- **PostgreSQL exposes no port**; only the app reaches it on the compose network. The dump script goes through `docker compose exec`.
- **Runs only while the Mac is awake and I'm signed in** (Docker Desktop starts at login; Q5: unreachable while asleep is fine). Containers come back by `restart: unless-stopped`.
- **Nothing is host-specific** (C-1, QA-14): the same compose file runs on any machine with Docker; the app image exists for `linux/amd64` and `linux/arm64`.
- History: until 2026-12 a Linux home server with the backup sidecar and a MacBook pulling dumps over SSH (WP-32, ADR-0007).
