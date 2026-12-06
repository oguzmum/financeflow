# State: import batch lifecycle

> **What this shows:** the states of one in-memory import batch ([ADR-0008](../adr/0008-migration-pipeline.md) §5,
> [ADR-0013](../adr/0013-recurring-import.md) §7).
> **What it omits:** the database state. A batch is never persisted; only a successful commit changes the DB.
> **Status:** WP-16, 2026-11-10; mappings chosen in the wizard: WP-52, 2026-12-06.

```mermaid
stateDiagram-v2
    [*] --> Analyzing: upload CSV\n(+ migration file for the first import)
    Analyzing --> Blocked: problems found\n(unmapped, invalid, unexplained,\nclosed account ≠ 0, file errors,\nconstraint violation in dry run)
    Analyzing --> Ready: no problems\n(dry run rolled back cleanly)
    Blocked --> Analyzing: mappings chosen\n(later imports)
    Ready --> Analyzing: mappings chosen
    Ready --> Committing: confirm
    Committing --> Committed: transaction committed
    Committing --> Failed: error → rolled back
    Failed --> Committing: retry
    Blocked --> Discarded: discard / expiry / restart
    Ready --> Discarded: discard / expiry / restart
    Failed --> Discarded: discard / expiry / restart
    Committed --> [*]
    Discarded --> [*]
```

| State | Meaning | DB changed? |
|---|---|---|
| Analyzing | Reading file and CSV, domain steps, dry run | No (dry run is rolled back) |
| Blocked | The preview has problems. Unmapped names of a later import are chosen in the wizard (same batch, analyzed again); everything else is fixed in the file or the source and uploaded again (new batch) | No |
| Ready | Preview clean; Confirm enabled | No |
| Committing | The real commit transaction is running | In progress, atomic |
| Committed | Import done, recorded in `import_run` | **Yes, fully** |
| Failed | Commit rolled back (e.g. the ledger changed since the preview, DB error). Retry or discard | No |
| Discarded | Removed by me, after 1 h without use, or by an app restart | No |

Rules:
- **At most one batch** exists at a time; a new upload replaces the old one.
- A batch keeps its upload. Choosing mappings analyzes it again (dry run included), so the preview always describes exactly what would be committed; mappings are written only with the commit.
