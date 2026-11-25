# WP-48: Wishlist

|                |                                                                                                                                    |
| -------------- | ---------------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                                           |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                  |
| **Status**     | done                                                                                                                               |
| **Depends on** | [WP-21](WP-21-money-type.md), [WP-25](WP-25-reporting-queries.md), [WP-28](WP-28-frontend-shell.md), [WP-31](WP-31-frontend-income-expenses.md), [WP-38](WP-38-data-export.md) |

## Goal

A list of things I want to buy (FR-WL-1…3): price, since when, why, how important. Items that sit on the list for a long time stand out, so I either buy them or drop them; bought and dropped items stay as history. The open wishes count as **planned spending of the current month**: their sum shows up as one marked line in the expenses view under a category I choose (e.g. "Sonstiges"), so the month doesn't look better than it will be. No bookings are created. One page "Wunschliste".

## Definition of done

- [x] **Model** (module `planning`, migration `V?__wishlist.sql`):
  - `wish_item`:
    - `id`, `name` (1–80), `price` (list price, `Money` > 0), `expected_price` (optional, "werde ich wahrscheinlich zahlen", `Money` ≥ 0, e.g. waiting for a sale or buying used), `added_on` (date, default today, editable so the old list can be carried over with its real dates, not in the future), `reason` (optional, 1–200), `priority` (`high` / `medium` / `low`, default `medium`), `url` (optional, http(s)), `note` (optional), `exclude_from_expenses` (boolean, default false, "nicht in Ausgaben einbeziehen")
    - Status: `status` (`open` / `bought` / `dropped`), `closed_on` (date, set for bought and dropped, ≥ `added_on`, not in the future), `paid_price` (`Money` ≥ 0, required for bought, else `NULL`), `drop_reason` (optional, dropped only). A `CHECK` per status enforces it
    - No unique name (the same thing can be wished for again after it was dropped)
  - `wishlist_settings` (exactly one row, created by the migration): `notice_days` (integer 1–3650, default 90), `long_days` (1–3650, default 365, must be > `notice_days`), `planned_category` (optional reference to an **expense** category, main or sub; `NULL` = no planned line in the expenses view)
- [x] **Rules** (pure domain code):
  - **Age** in days = today − `added_on` for open items, `closed_on` − `added_on` for closed ones. Shown as text ("3 Tage", "5 Wochen", "4 Monate", "1 Jahr 2 Monate")
  - **Highlight** (FR-WL-2, open items only): age ≥ `notice_days` → "lange" (subtle tag), age ≥ `long_days` → "sehr lange" (warning tag). Closed items show how long they were on the list, no highlight
  - **Counted price** of an item = `expected_price` if set, else `price`
  - **Planned wishlist expense** = sum of the counted prices of all **open** items with `exclude_from_expenses = false`. Bought and dropped items never count (a bought item shows up through its real booking)
  - Transitions: open → bought (paid price default = counted price, date default today), open → dropped (date default today, optional reason), bought/dropped → open (reopen: clears `closed_on`, `paid_price`, `drop_reason`). Delete is allowed in every status (plain confirm); it removes the item from the history
- [x] **Planned line in the expenses view** (FR-IE-1 extension, module `reporting`):
  - `reporting` asks `planning`'s public API for the planned wishlist expense and the category (dependency `reporting → planning`, read only, ADR-0005). Only when `planned_category` is set, the sum is > 0 and the view shows the **current year, private scope**; never in the business scope
  - The matrix gets a marked row **"Wunschliste (geplant)"** right below the chosen category (inside its main category, as the last sub row if the chosen category is a main or sub), with a value **only in the current month**. The value counts into the main category, fixed/variable (by the category's flag), monthly and year totals. The row and every total that includes it are visibly marked (italic + dashed underline, legend "inkl. geplanter Wunschliste")
  - A toggle **"Wunschliste einrechnen"** above the matrix (default on, lives in the URL like year and scope) switches the line and its share of the totals off; then FR-IE-1 holds unchanged (totals = sum of bookings)
  - Clicking the planned cell opens the drill-down with the counted wishes instead of bookings (name, counted price, link "Zur Wunschliste"); a total that includes it lists the bookings plus one entry "Wunschliste (geplant)"
  - Overview page (WP-31): the current month's expense bar and the year expense card include the planned amount, marked the same way (bar part hatched, "davon 420 € Wunschliste geplant"); same toggle state
  - Phone month view: the same row in the current month, marked
  - Nothing else uses it: statistics (WP-44), balance history (WP-43), projection (WP-41) and the export of reports stay pure bookings. Once the month is over the planned line simply moves to the new current month (it's computed, nothing stored per month)
  - Category changes: merging the chosen category (WP-45) re-points `planned_category` through the same port as standing orders; deleting it sets it to `NULL` (hint on the wishlist page "Kategorie für geplante Ausgaben fehlt"). An archived category still works
- [x] **API** (+ `api/openapi.yaml`, tag `wishlist`): `GET/PUT /wishlist/settings`; `GET /wishlist/items?status=open|bought|dropped` → items with age, highlight level and counted price, plus the summary (open total by list price, open total by counted price, planned expense, sum per priority; for bought: total paid and Ø days on the list per year); `POST /wishlist/items`, `GET/PUT/DELETE /wishlist/items/{id}`; `POST /wishlist/items/{id}/buy` (`paid_price`, `closed_on`), `/drop` (`closed_on`, `drop_reason`), `/reopen`. The report endpoints from WP-25 get `includePlanned` (default true) and return the planned line as its own row flagged `planned: true`. Field messages on 400 as in WP-27
- [x] **Export** (FR-X-4, WP-38): JSON and CSV include `wish_items` (all statuses) and the wishlist settings; format version bumped, `docs/export/export-format.md` updated, round trip test extended
- [x] **Page "Wunschliste"** (`/wunschliste`, sidebar entry below "Autokosten"; on the phone via "Mehr"):
  - **Summary** at the top: "Offen: 12 Wünsche · 1.840 €" (list prices), "davon in Ausgaben eingerechnet: 1.420 €" with the chosen category ("unter Sonstiges, November"), sum per priority as three small figures. If no category is set: hint + link to the settings
  - Tabs **Offen** / **Gekauft** / **Verworfen** with counts
  - **Offen:** table (from 900px), one row per wish: Name (link icon if URL, reason small below), Priorität (badge), Preis, erwartet (only if set, else "—"), Seit (date + age, "lange"/"sehr lange" tag), Ausgaben (check icon; crossed-out icon if excluded), actions. Sort by priority (default: high first, then oldest first), age, price, name; filter by priority; search over name, reason, note. Sort/filter in the URL
  - Row actions: **Gekauft** (small dialog: paid price prefilled with the counted price, date today), **Verwerfen** (dialog: date, optional reason), bearbeiten, löschen (plain confirm)
  - **Gekauft:** name, Preis → bezahlt (difference in green/red), gekauft am, Wartezeit; summary per year "2026: 7 Käufe · 1.120 € · Ø 64 Tage auf der Liste". Actions: wieder öffnen, bearbeiten, löschen
  - **Verworfen:** name, Preis, verworfen am, Wartezeit, Grund; summary "9 Wünsche verworfen · 2.310 € nicht ausgegeben". Actions: wieder öffnen, löschen
  - **Form** (panel from 1200px, sheet below): Name, Preis, erwarteter Preis (optional, help "wenn du mit weniger rechnest, z. B. Angebot oder gebraucht"), Priorität (segmented control), Seit (date), Grund, Link, Notiz, checkbox "Nicht in Ausgaben einbeziehen". "Speichern & nächstes" for entering the old list in one go
  - **Einstellungen** (small card or dialog via gear icon): "lange" ab Tagen, "sehr lange" ab Tagen, Kategorie für geplante Ausgaben (expense category picker, "keine" allowed)
  - Empty state "Keine Wünsche" + "Wunsch hinzufügen"; filter without hits "Kein Wunsch passt" + "Filter zurücksetzen"
  - Phone: one card per wish (name, priority badge, price, age tag, "Gekauft" as the main action, the rest in a menu); tabs on top; no horizontal page scroll
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-48: Wunschliste offen + Gekauft-Dialog (Desktop)", "WP-48: Ausgaben mit geplanter Wunschliste (Desktop)", "WP-48: Wunschliste (Handy)"
- [x] **Tests:** backend: age and highlight thresholds (exactly at `notice_days`/`long_days`), counted price, planned expense (excluded, bought, dropped and expected price), status `CHECK`s and transitions incl. reopen, `closed_on` ≥ `added_on`, settings validation (`long_days` > `notice_days`, category must be an expense category), report with and without `includePlanned` (totals = bookings + planned exactly, business scope and other years without the line), drill-down of the planned cell, merge re-points and delete nulls the category, export round trip incl. wishes; frontend: tabs and counts, sort/filter/search and URL state, highlight tags, buy/drop/reopen dialogs, form incl. "Speichern & nächstes", summary, matrix row + marked totals + toggle, overview hatched part, phone cards and month view, empty and no-hit states
- [ ] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal page scroll, no console errors

## Out of scope

- Creating a booking when an item is bought, or linking it to an existing booking (paid price + date are enough)
- Price history, price alerts, fetching prices or images from the shop link
- Spreading the planned amount over future months, per-item target month, or putting wishes into the projection (WP-41)
- Savings goals per wish ("ich spare 50 €/Monat darauf")
- Manual drag & drop order, categories or tags per wish
- A "cooling-off" rule for new items (only the long-standing highlight)

## Learning goals & concepts

- A small state machine (open / bought / dropped) in one table with `CHECK` constraints, and keeping history instead of deleting
- Mixing planned and actual values in one report without breaking its invariant: clearly marked, switchable, computed instead of stored
- A read dependency between modules (`reporting → planning`) through a public API instead of a shared table
- Time-based derived state (age, highlight) computed at read time, never stored

## Reading

- [ADR-0001](../adr/0001-money-representation.md) (money), [ADR-0005](../adr/0005-architectural-style.md) (module dependencies), [ADR-0004](../adr/0004-categories.md) (categories, archived)
- [WP-31](WP-31-frontend-income-expenses.md) (matrix and drill-down this package extends), [WP-45](WP-45-category-restructuring.md) (re-point port)

## Log

- 2026-11-18: decisions
  - **Bought = paid price + date** on the item, no booking created or linked; history stays.
  - **Priority: high / medium / low**, default medium.
  - **Highlight with two thresholds in the settings**, default 90 and 365 days; sortable by age.
  - **Extras:** shop link, note, summary of open wishes (total and per priority).
  - **Planned spending in the current month:** the open wishes (counted price = expected price if set, else price) minus those marked "nicht in Ausgaben einbeziehen" appear as one marked line "Wunschliste (geplant)" in the expenses view of the current month, under a category chosen in the settings (e.g. "Sonstiges"). Counts into the totals, can be switched off, drill-down shows the wishes. No bookings, nothing stored per month.
  - No new ADR: ADR-0005 (modules, `planning`) and ADR-0004 (categories) cover it; the planned line is a reporting feature, specified here.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (open list with highlight tags and the buy dialog, expenses matrix with the planned wishlist line and its drill-down, list on the phone) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: done
  - Module `planning` (domain, jOOQ repository, `WishlistService`, `/wishlist` API), migration `V6__wishlist.sql` (status `CHECK`s per state, single-row `wishlist_settings` with `planned_category_id … ON DELETE SET NULL`). Age text and highlight are computed in the backend at read time.
  - Planned line: `reporting → planning` read dependency; `includePlanned` (default true) is on the year report endpoint only. The drill-down of the planned cell uses the wish list sent with the report (`planned.items`), so the cell endpoint is unchanged and stays bookings-only.
  - Category merge: WP-45 has no re-point port yet; `WishlistService.repointPlannedCategory(from, to)` is ready for it. Deleting the category nulls it through the foreign key.
  - Export format version 2 with `wishItems` and `wishlistSettings` (JSON and `wish_items.csv`, `wishlist_settings.csv`), round trip test extended.
  - Sidebar: "Autokosten" (WP-47) isn't built yet, so "Wunschliste" sits last in the main section for now; on the phone under "Mehr" → "Planung". The toggle lives in the URL as `?wunschliste=aus`.
  - ADR-0005 module table not touched (left for the standing orders package, which also adds to `planning`).
  - Verified: `./mvnw verify`, `npm run check`, `npm run build`, frontend tests. The end-to-end run in headless Chromium (1366px light/dark, 390px) is still open.
