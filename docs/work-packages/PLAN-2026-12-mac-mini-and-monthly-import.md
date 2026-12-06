# Plan (2026-12): Mac mini, Money Manager stays, all-time statistics

> Working plan for the next packages. Once the open questions are answered, each package gets its own
> `WP-NN-<slug>.md` file in the usual format and a row in [README.md](README.md).

## What changed

1. **The home server is gone.** A Mac mini (Apple Silicon, arm64) becomes my main work machine **and** the host for
   FinanceFlow. Whether it runs 24/7 is still open.
2. **Money Manager stays the place where I capture bookings.** FinanceFlow gets the data by CSV import: once the full
   history (2019 until today), then **one month at a time**.
3. **Capturing bookings in FinanceFlow goes away for now**, but the code stays, behind a feature toggle.
4. **All-time figures:** overview, statistics etc. should also show the whole period, not only one year at a time.

## Consequences for existing decisions

| Decision | Today | Afterwards |
| --- | --- | --- |
| [ADR-0007](../adr/0007-backup-and-restore.md) Backup | Sidecar container (nightly + pre-start dump, restore check), MacBook pulls a copy over SSH, marker file, banner in the app | Superseded by [ADR-0012](../adr/0012-backup-on-the-mac-mini.md): plain `pg_dump` on the Mac mini, no sidecar, no MacBook pull, monthly dump, slim warning in the app (details: WP-51) |
| [ADR-0008](../adr/0008-migration-pipeline.md) Migration | **One-time** import, empty-ledger guard, module meant to be deleted after cutover | Superseded in parts by [ADR-0013](../adr/0013-recurring-import.md): recurring import per period, module stays (WP-52) |
| [ADR-0009](../adr/0009-standing-orders.md) / [ADR-0010](../adr/0010-financing.md) | Standing orders and financings **book automatically** (`BookingGenerator`) | Would duplicate the bookings that come from Money Manager → must not book while capture is off (WP-53) |
| FR-IMP-3, FR-IMP-5, QA-2 | "Re-runnable before cutover", no duplicate detection, no undo of a single import | Rewritten for a recurring import (WP-52) |
| FR-TX-1/2 (capture), QA-11 | MVP | Inactive behind the toggle (WP-53) |
| CI images | `linux/amd64` only | Mac mini needs `linux/arm64` (WP-50) |
| [Runbook](../operations/runbook.md), [c4-container](../diagrams/c4-container.md), [backup-flow](../diagrams/backup-flow.md) | Linux home server + MacBook | Mac mini only |

## Packages

Suggested order: **WP-53 → WP-52 → WP-50 + WP-51 → initial import on the Mac mini → WP-54.**
WP-54 doesn't depend on the others and can run any time.

| WP | Title | Owner | Depends on |
| --- | --- | --- | --- |
| [WP-50](WP-50-mac-mini.md) | Run on the Mac mini | `claude` | — |
| [WP-51](WP-51-mac-mini-backups.md) | Simple backups on the Mac mini (sidecar and MacBook pull removed) | `claude` | WP-50 |
| [WP-52](WP-52-recurring-import.md) | Recurring Money Manager import (monthly) | `claude` | WP-24, WP-30 |
| [WP-53](#wp-53-capture-behind-a-feature-toggle) | Capture behind a feature toggle | `claude` | WP-37, WP-39, WP-42 |
| [WP-54](#wp-54-all-time-figures) | All-time figures in overview, evaluation and statistics | `claude` | WP-25, WP-31, WP-44 |

---

## WP-50: Run on the Mac mini

**Goal:** FinanceFlow runs on the Mac mini, starts by itself after a reboot/login, and is reachable from my phone in
the home network (and via VPN, if wanted).

**Definition of done (draft):**

- [ ] CI builds the app image for `linux/arm64` (multi-arch with `amd64`, or arm64 only)
- [ ] Container runtime on macOS chosen and documented (Docker Desktop / OrbStack / Colima), incl. start at login and
      `restart: unless-stopped` actually bringing the containers back after a reboot
- [ ] `compose.yaml` without the backup services (WP-51); the DB data volume and `.env` documented for macOS
- [ ] Sleep/energy settings documented: what happens to the app when the Mac sleeps, what I set if it should be
      reachable all the time
- [ ] Data from the old server handled (see open questions)
- [ ] Runbook rewritten for the Mac mini (first installation, upgrade, restore); C4 container diagram updated; the
      "any Linux host" claim (QA-14) checked
- [ ] Verified: fresh installation on the Mac mini, reboot, app comes back, phone reaches it

**Out of scope:** auth (WP-14 stays deferred), TLS/reverse proxy, remote access beyond LAN/VPN.

**Decisions:** Q1–Q5 below.

---

## WP-51: Simple backups on the Mac mini

**Goal:** A monthly dump of the database on the Mac mini, without the sidecar container, without the MacBook pull.
Only a slim warning in the app if the dump is too old. Simple enough that it just runs.

**Definition of done (draft):**

- [ ] New ADR "Backup on the Mac mini" (supersedes ADR-0007): what is backed up, where, how often, how long kept,
      how restored
- [ ] Script `deploy/mac/backup.sh`: `pg_dump -Fc` via `docker compose exec db` into the folder from an env var, `.sha256`, status file for the app,
      retention; launchd checks daily and dumps only if the last dump is older than a month (so a sleeping Mac catches up)
- [ ] Before an upgrade: one dump by the upgrade instructions/script (replaces the pre-start dump)
- [ ] **Removed:** `deploy/backup/*` (sidecar image), services `backup` and `backup-prestart` in `compose.yaml`,
      `deploy/server/financeflow-backup-ssh`, `deploy/mac/pull-backup.sh` + plist, CI step for the backup image,
      `BACKUP_*` env vars except the dump folder; banner (`app/backup.tsx`), `BackupStatusReader` and the
      details on the "Mehr" page **simplified** to "last monthly dump too old / last run failed" (Q9); tests, `openapi.yaml`
- [ ] Docs: ADR index, runbook "Backup/Restore", backup-flow diagram (delete or replace), quality scenarios S-7.x
      and QA-7 adjusted
- [ ] Verified: dump runs via launchd, restore of a dump into a fresh DB works (by hand, documented)

**Out of scope:** cloud backup (C-4 stays), point-in-time recovery.

**Decisions:** Q6–Q10 below.

---

## WP-52: Recurring Money Manager import

**Goal:** Money Manager stays the source. FinanceFlow imports the **full history once** and afterwards **one month at
a time**, without duplicates and without losing rows. The wizard I already have (upload, preview, problems,
confirm) is reused.

**Sketch (to be confirmed):**

- The empty-ledger guard (ADR-0008 §3) is replaced by a **period guard**: every import has a period (from–to, taken
  from the file name `CASHBOOK_<from>~<to>.csv` and checked against the rows). The preview shows it.
- Every import is recorded (period, file name, time, counts, balances) → list "Bisherige Importe" on the migration
  page. `import_source_row` keeps the lineage per import.
- Overlap with an already imported period: either **blocked**, or the period is **replaced** (delete the imported
  bookings of that period, import the new ones in the same transaction). See Q11.
- Gap between the last imported period and the new one → warning or block (Q12).
- **Mappings:** categories, subcategories and accounts must exist in FinanceFlow and be mapped; new combinations from
  Money Manager block the import as today, with a hint how to map them (Q13).
- Accounts closed in FinanceFlow but with rows in the new file → problem.
- Preview: balance per account after the import, to compare with Money Manager.
- The module `migration` stays (no deletion after cutover); name in the UI maybe "Import" instead of "Migration".

**Definition of done (draft):**

- [ ] New ADR "Recurring import" (supersedes ADR-0008 §3, §5 parts, §6), requirements FR-IMP-\* and QA-2 rewritten
- [ ] Schema: import record (period, file, time, counts) + link from `import_source_row` / booking to it
- [ ] Period guard, overlap and gap rules, mapping against the existing ledger tree
- [ ] Initial full import still possible on an empty ledger (creates accounts/categories as today)
- [ ] Wizard: shows the period, previous imports, overlap/gap problems; list of imports
- [ ] Tests: two consecutive months; same month twice; overlap; gap; month with a transfer pair; balance correction
      rows; new category in Money Manager; row on a closed account; full rollback on any failure
- [ ] Verified end to end with fictional data: full history, then two single months, balances = Money Manager

**Out of scope:** automatic fetching of the export (Money Manager has no API), fuzzy duplicate detection.

**Decisions:** Q11–Q17 below.

---

## WP-53: Capture behind a feature toggle

**Goal:** Nobody can create bookings in FinanceFlow by accident while Money Manager is the source. The code stays and
can be switched on again.

**Definition of done (draft):**

- [ ] Toggle "Buchungen in FinanceFlow erfassen" as a **switch in the app** (stored in the DB, default **off**), read by the frontend via
      the existing system-info endpoint
- [ ] Off: no capture button in the sidebar, no FAB on the phone, no "Buchung erfassen" in empty states (overview,
      bookings, statistics); empty states point to the import instead
- [ ] Off: backend refuses `POST /bookings` (and whatever else is decided in Q18) with a clear error; tests for both
      states
- [ ] Off: **no automatic bookings** from standing orders and financings (Q19); projection, debt chart etc. keep
      working from the plan data
- [ ] On: everything behaves as today (existing tests run with the toggle on)
- [ ] Requirements/ADR-0009/ADR-0010 note the toggle

**Out of scope:** removing any capture code.

**Decisions:** Q18–Q21 below.

---

## WP-54: All-time figures

**Goal:** Besides "one year", every evaluation can show **the whole period** (first booking until today).

**Candidates (to be confirmed in Q22–Q25):**

- **Übersicht:** option "Gesamt" next to the years: income, expenses, result per **year** (instead of per month) as
  cards, chart and table; key figures over all years (sum, Ø per year, Ø per month)
- **Ausgaben/Einnahmen (matrix):** option "Gesamt": columns = **years** instead of months, rows = categories as today,
  drill-down per (category, year)
- **Statistik:** option "Gesamt": key figures over all full months (Ø expenses/income per month, overall savings
  rate), shares over the whole period, comparison of the years against each other (instead of Y vs. Y−1); the trend
  already has "Alles"
- Same base rules as WP-25/WP-44 (shared filter, transfers/corrections never, scopes never mixed, future bookings
  excluded) and the same invariants (all-time totals = sum of the year totals)

**Definition of done (draft):** API extended (e.g. `year=all` or own endpoints), pages with the "Gesamt" option in
the URL, drill-down sums = shown values, benchmark on the 150k dataset below QA-9, design checked with me first.

**Decisions:** Q22–Q25 below.

---


## Decisions (2026-12-06)

### WP-50 Mac mini

- **Q1** Container runtime: **Docker Desktop** ("start when you sign in" on).
- **Q2** **Home network only**, no VPN.
- **Q3** Bookings start **from scratch** (initial import from Money Manager). Planning data I entered in FinanceFlow
  lately *may* be carried over → see follow-up F1.
- **Q4** Images keep coming **from CI**, now also for `linux/arm64`.
- **Q5** App unreachable while the Mac sleeps: **fine**.

### WP-51 Backups

- **Q6** Dumps into **a folder on the Mac**, path set by an **environment variable**.
- **Q7** **One dump per month** is enough (how many to keep: F3).
- **Q8** **Dump + checksum only**, no automatic restore check; manual restore documented.
- **Q9** No macOS notification, but a **warning in the FinanceFlow UI** (slim version of today's banner: last dump
  too old or last run failed). So the app keeps reading a small status file from the dump folder.
- **Q10** Open → F2.

### WP-52 Import

- **Q11** Same month again → **replace** it.
- **Q12** Gap → **block**, naming the missing month(s).
- **Q13** Mappings **in the database** after the first import; new combinations are mapped **in the wizard**.
  (Money Manager categories will rarely change.)
- **Q14** Old months are rarely changed → no special "re-import a whole year" feature (replacing a range still works).
- **Q15** Only complete months, **but** I usually import on the **last day** of the month → see F4.
- **Q16** The import **may create new accounts** (in the wizard: create or map to an existing one).
- **Q17** "Migration" becomes **"Import"** in the UI.

### WP-53 Capture toggle

- **Q18** Toggle off → bookings also **can't be edited or deleted**.
- **Q19** Standing orders and financings are **planning data only** while the toggle is off: no automatic bookings,
  the "book payment"/occurrence buttons hidden.
- **Q20** Toggle as a **switch in the app** (stored in the database), not an env var.
- **Q21** Category and account management **stays** as it is.

### WP-54 All-time figures

- **Q22** **All three** pages: overview, expenses/income matrix, statistics.
- **Q23** Matrix "Gesamt" = **one sum column** per category (no year columns).
- **Q24** Statistics "Gesamt": **years compared with each other** + **total income and expenses over all years**
  (details: F5).
- **Q25** **Free period** as well (granularity: F6).

### Follow-ups (2026-12-06)

- **F1** ~~Move the MacBook database~~ → **Start from scratch** on the Mac mini (decided 2026-12-06, nothing of the
  current setup has to be kept). Consequences:
  - WP-50: fresh installation, no data move. The MacBook stack is stopped once the Mac mini runs.
  - WP-52: the first import on the empty ledger is the **full history** (CSV + `docs/private/migration.yaml`, as
    today); its mappings are then stored in the database and become the first import record. No baseline migration
    for old data needed.
  - Standing orders, financings etc. are entered again by hand on the Mac mini.
- **F2** **Yes**: `deploy/mac/upgrade.sh` = dump → `docker compose pull` → `docker compose up -d`.
- **F3** Keep **only the latest** dump (Money Manager can always be re-imported). The retention env var stays, default 1.
- **F4** **Yes**: the running month may be imported; it is marked "unvollständig" and the next import must start
  with that month and replaces it. (So with an import on the last day, each monthly file covers the previous month
  again plus the new one.)
- **F5** Statistics "Gesamt" compares the years **per category** as well (rows = categories, columns = years), plus
  totals per year (income, expenses, result, savings rate) and income/expenses over all years.
- **F6** Free period in **whole years** (from–to year).
- **F7** Replacing a period deletes **all** bookings in it, not only imported ones (Money Manager is the only source).
  With capture off there are no others anyway; if capture is switched on, the preview lists the non-imported
  bookings that will go.
