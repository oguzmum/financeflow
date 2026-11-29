# WP-45: Category merge, split & move

|                |                                                                                                                                                  |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| **Owner**      | `claude`                                                                                                                                         |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                                |
| **Status**     | done                                                                                                                                             |
| **Depends on** | [WP-07](WP-07-category-evolution.md), [WP-29](WP-29-frontend-master-data.md), [WP-35](WP-35-transaction-write-model.md), [WP-39](WP-39-standing-orders.md), [WP-42](WP-42-financing.md) |

## Goal

Let the category tree change after the migration without breaking any report (FR-CAT-3, QA-4). Three operations from [ADR-0004](../adr/0004-categories.md) that haven't been built yet: **merge** (rule 7), **split** (rule 8) and **move a subcategory** (rule 6). Split gets a tool to **re-assign** existing bookings, because "create new categories + archive the old one" already works by hand today. Backend and UI in one package.

## Definition of done

- [x] **Common rules** for all operations (module `ledger`, through `CategoryService` / `BookingService`, one transaction each, all or nothing):
  - Only within one kind (income stays income, FR-CAT-4). The target must be **active** (not archived, and not under an archived main category)
  - **The grand total per year and kind never changes** (QA-4). Main-category and fixed/variable subtotals may shift, because history follows the current tree (ADR-0004, SCD type 1). The preview says which ones shift
  - Every operation has a **dry run** that returns the same preview the UI shows. The real call checks again and fails with `409` if the data changed in between (preview counts are sent back as a guard)
  - Bookings on closed accounts are re-pointed too (a category change doesn't touch a balance, ADR-0003 rules 13–14 stay intact)
  - No undo and no history table. Protection = preview + confirmation + the nightly backup (ADR-0007)
- [x] **Merge** source → target (same kind):
  - Allowed: sub → sub, sub → main (the bookings become the target's own, shown as "(ohne Unterkategorie)"), main → main, main without subcategories → sub. A main **with** subcategories into a subcategory is rejected (two levels only, merge the subs first)
  - Main → main: the source's **subcategories move with it** under the target. A sub whose name already exists under the target (case-insensitive) is **merged** into that sub automatically. The source's own bookings become the target's own
  - Re-points everything that references the source: **bookings**, **standing orders** (WP-39) and **financings** (WP-42), then deletes the empty source (and its emptied subs). `ledger` doesn't know `planning`: it defines an outbound port (e.g. `CategoryReferences.repoint(from, to)`), `planning` implements it, and it runs in the same transaction (dependency direction as in ADR-0005)
  - Expense main → main with a different cost type: the source's bookings now count as the target's cost type. The preview warns ("23 Buchungen wechseln von fix zu variabel")
  - The source may be archived (a typical clean-up: old Money Manager category into today's one)
- [x] **Move** a subcategory to another main category of the same kind (ADR-0004 rule 6): changes `parent`, nothing else. A name clash under the new parent is rejected with the hint "Stattdessen zusammenführen?". Cost type follows the new parent (preview warns as for merge). Mains can't be moved; turning a sub into a main or a main into a sub (other than by merge) is out of scope
- [x] **Re-assign bookings** (the split tool, also usable on its own): from one source category, filter its **own** bookings (not those of its subs) by period (from/to) and text (note/description, as the WP-37 search), tick them in a list (all ticked by default, sum of the ticked ones shown live), choose an active target category of the same kind, apply. Uses the existing booking list (`GET /bookings` with `categoryId`, `from`, `to`, `q`; add an exact-category flag if `categoryId` on a main includes its subs today). Applied as one transaction through `BookingService` rules, at most 5 000 bookings per call
- [x] **Split assistant** on top of that: step 1 name 2–5 new categories (subs under the same main, or new mains with cost type for an expense main), step 2 re-assign as above (repeatable, one target per round, shows what's left in the source), step 3 finish: the source is **archived** (ADR-0004 rule 8), or **deleted** if no bookings and no references are left. Leaving bookings in the archived source is fine
- [x] **API** (+ `api/openapi.yaml`):
  - `POST /categories/{id}/merge` `{ targetId, dryRun, expected? }` → preview: bookings (count, sum, first/last date), standing orders, financings, subcategories that move / merge (name pairs), cost-type change (count + direction), main categories whose totals shift
  - `POST /categories/{id}/move` `{ parentId, dryRun, expected? }` → preview: bookings (count, sum), standing orders, financings, cost-type change, main categories whose totals shift
  - `POST /bookings/reassign-category` `{ bookingIds[], targetCategoryId, dryRun }` → count, sum, cost-type change; every booking must belong to the same source category, otherwise `422`
  - Split has no endpoint of its own: the UI uses create (`POST /categories`), reassign and archive/delete
  - Errors: `422` for wrong kind, archived target, main-with-subs into sub, name clash on move, source = target or target under the source; `409` when the guard doesn't match
- [x] **UI** on the Kategorien page (WP-29), side panel from 1200px, sheet below:
  - Category panel gets a section "Umbauen" with "Zusammenführen …", "Aufteilen …", "Verschieben …" (move only on subs) and "Buchungen umbuchen …"
  - Merge: pick the target (picker of active categories of the same kind, source and its subs excluded) → preview → confirm by **typing the source name**, button "Zusammenführen" in the danger style
  - Move: pick the new main category → preview → confirm (no typing, it's reversible by moving back)
  - Split: three-step assistant as above, with a step indicator; can be left after any step, the new categories stay
  - Re-assign: filter row, list (date, account, amount, note) with checkboxes and "alle / keine", target picker, live sum, apply
  - After an operation: toast with what happened ("312 Buchungen nach „Freizeit“ verschoben, „Hobby“ gelöscht"), tree reloads, open reports refetch. A remembered UI selection with a deleted category id (e.g. the WP-44 trend picker) falls back to its default
  - Phone: same flows in the sheet, list as cards, no horizontal page scroll
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-45: Zusammenführen mit Vorschau (Desktop)", "WP-45: Aufteilen, Schritt 2 Umbuchen (Desktop)", "WP-45: Unterkategorie verschieben (Handy)"
- [x] **Tests:** backend: each allowed and rejected merge direction; subs move along and same-name subs merge (case-insensitive); standing orders and financings re-pointed and their next run books into the target; source deleted, archived source accepted, archived target rejected; move with name clash, cost-type change on merge and move; reassign all-or-nothing (one invalid id → nothing changed), only the source's own bookings, bookings on a closed account; dry run changes nothing and matches the real result; `409` on a stale guard. Invariant on the WP-25 random dataset: after random merges, moves and reassigns the **year totals per kind and scope are unchanged** and every booking still satisfies ADR-0004 rules 1–4. Frontend: pickers exclude the right categories, typed-name confirmation, split steps, reassign selection and live sum, fallback of a stale category id
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Undo / merge history, "merged into" pointers (ADR-0004 option 5B, rejected)
- Promoting a sub to a main or demoting a main to a sub (other than merging into a sub), moving between kinds
- Rule-based automatic re-assignment (e.g. "note contains X → always category Y") and re-assigning across several source categories at once
- Changing the private migration file (obsolete after cutover, ADR-0004 rule 15)
- Tags (FR-TX-5)

## Learning goals & concepts

- SCD type 1 in practice: which totals are stable after a merge and which aren't, and how to state that in a preview
- Dry run and optimistic guards: the same code path for preview and apply, and why the apply re-checks
- Keeping module dependencies one-way when a write in `ledger` must reach `planning` (outbound port / SPI)
- Bulk updates in one transaction while keeping per-row domain rules

## Reading

- [ADR-0004](../adr/0004-categories.md) (rules 6–10), [ADR-0005](../adr/0005-architectural-style.md) (module boundaries), [ADR-0009](../adr/0009-standing-orders.md), [ADR-0010](../adr/0010-financing.md)
- [WP-29](WP-29-frontend-master-data.md) (category page), [WP-37](WP-37-frontend-capture.md) (booking list and search)
- Kimball: _The Data Warehouse Toolkit_, SCD chapter

## Log

- 2026-11-18: decisions
  - **Scope: merge, split and move** in one package. Move (ADR-0004 rule 6) wasn't built in the MVP, because the update API has no `parent`.
  - **Split comes with a re-assign tool** (filter by period and text, tick, move). Without it, split is just create + archive, which already works.
  - **Main → main merge: the subcategories move along**; same-name subs under the target are merged automatically. All directions within one kind, except a main with subs into a sub.
  - **Protection: preview + confirmation** (typing the name for merge), no undo; the backup covers mistakes.
  - Also settled: merge re-points standing orders and financings through a port implemented by `planning`; the target must be active; dry run on every operation with a guard against stale previews. No new ADR: ADR-0004 rules 6–8 already decide history and archiving; the details above only refine them.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (merge with preview and typed confirmation, split step 2 re-assign, moving a subcategory on the phone) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: built
  - **Backend** (`ledger`): `CategoryService.merge` / `move` and `BookingService.reassignCategory`, each one transaction; the dry run and the real call run the same code and return the same `RestructurePreview` (bookings count/sum/first/last, standing orders, financings, subcategory moves/merges, cost-type change, main categories whose totals shift). The guard (`expected`: booking count, sum, standing orders, financings) fails with `409 CATEGORY_CHANGED`. New rules `CATEGORY_NAME_CLASH` (422) and `CATEGORY_CHANGED` (409); everything else reuses `CATEGORY_INVALID`, `CATEGORY_KIND_MISMATCH`, `CATEGORY_ARCHIVED`, `CATEGORY_NOT_FOUND`, `BOOKING_NOT_FOUND`. No migration needed: merge and move are plain `UPDATE`s on the existing columns.
  - **Port**: `ledger` defines `CategoryReferences` (`usage`, `repoint`); `planning` implements it (`PlanningCategoryReferences`) for standing orders, financings and the wishlist's planned category (`WishlistService.repointPlannedCategory` from WP-48 is now called). `CategoryService` gets it through an `ObjectProvider`, because `WishlistService` itself depends on `CategoryService`. Deleting a category now also checks the port, so a category still used by a standing order or financing gets `409 CATEGORY_IN_USE` with a clear message instead of a constraint error.
  - **API**: `POST /categories/{id}/merge`, `POST /categories/{id}/move`, `POST /bookings/reassign-category` (1–5 000 ids), `GET /bookings?exactCategory=true`.
  - **UI**: section "Umbauen" in the category panel; merge (picker → preview → type the name, danger button), move (preview, name clash offers "Zusammenführen …" with the same-name subcategory preselected), re-assign (date/text filters, list with checkboxes, alle/keine, live sum, preview, apply), split assistant (three steps with the step indicator). Restructuring panels are wider (440–520px) from 1200px, sheet below. After an operation the tree, booking lists, reports, standing orders, financings and the wishlist refetch. Stale category ids fall back: the statistics trend picker to "Alle", the booking list's category filter to none.
  - Decisions/deviations: a **subcategory** splits into new siblings, a **main category** splits into new main categories (with cost type for expenses); new subcategories under the source main would be archived together with it in step 3. Moving or merging subcategories out of an **archived main** keeps them archived (their own flag is set), so nothing becomes active by accident. The re-assign text filter is the WP-37 search, so it also matches category names. Re-assign lists at most 5 000 bookings per round (the API limit) and says so when there are more. Re-assign has no guard (no `expected`): it moves exactly the ticked ids and fails as a whole if one is no longer on the source.
  - Verified: `./mvnw verify` green (274 backend tests incl. new `CategoryRestructuringApiIT`, `CategoryMergeReferencesIT` with the generator booking on the target, and `CategoryRestructuringInvariantIT`: 40 random merges/moves/re-assigns on the WP-25 random dataset keep every year total per kind and scope and ADR-0004 rules 1–4); 320 frontend tests, `npm run check`, `npm run build`. End to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px: merge with preview and typed name, split with re-assign by text filter, move with name clash → merge, move with apply, re-assign list on the phone; no horizontal scroll, no console errors. Fixed there: the wide panel kept the narrow flex basis.
