# WP-29: Frontend: accounts & categories management

|                |                                   |
| -------------- | --------------------------------- |
| **Owner**      | `claude`                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy |
| **Status**     | done                              |
| **Depends on** | [WP-28](WP-28-frontend-shell.md)  |

## Goal

Screens to manage accounts and the category tree (FR-X-2, FR-X-3, FR-CAT-\*).

## Definition of done

- [x] List/create/edit/archive accounts ("archive" = close, FR-ACC-0)
- [x] Category tree editor incl. fixed/variable flag
- [x] Works on mobile

## Log

- 2026-11-17: Built, following the WP-18 screens "Konten" and "Kategorien".
  - **Accounts** (`features/accounts/`): one section per scope with its total, a card per top-level account (kind tag, balance, group balance with "… selbst" and the sub-accounts when it has any), closed accounts (sub-accounts included) in a collapsible list, most recently closed first. Side panel from 1200px, sheet below, same as the booking list. Panel tabs: Bearbeiten (name, kind, scope; scope only on top-level accounts, sub-accounts follow their parent, ADR-0003 rule 2; delete with a second click), Saldo korrigieren, Schließen. Closed accounts only get Bearbeiten (rename, delete).
  - **Balance correction**: computed balance on the chosen date from `GET /accounts?asOf=`, real balance typed in (signed: new `parseBalanceInput` in `lib/money`, allows `0` and a minus), live preview of the correction or "Stimmt schon, es wird nichts gebucht". One `Idempotency-Key` per opened form, as in capture.
  - **Close**: date (today), names the open sub-accounts that close along, needs a second click. Balance and later-booking checks stay on the server; its German message is shown.
  - **Brokerage**: card says "Eingezahlt, nicht der Kurswert" (ADR-0003 consequence).
  - **Categories** (`features/categories/`): Ausgaben/Einnahmen switch, tree as rows with collapsible main categories, cost type column for expenses, archived entries tagged. Panel: create main (cost type for expenses) or subcategory (no cost type), rename, cost type, archive/restore, delete. Only changed fields are sent. Client-side checks mirror the contract (1–60 chars, no `/`). Delete is disabled while a main category has subcategories; a subcategory archived through its main category can only come back there.
  - After any change, accounts, categories, bookings and reports are refetched (names and balances show up everywhere).
  - Deviation from WP-18: no category move between main categories (ADR-0004 rule 6); `CategoryUpdate` has no `parentId` yet.
  - Verified: `npm run check`, `npm run build`, 129 frontend tests (new: model tests, page tests for create, sub-account, correction incl. "nothing to book", refused close, refused delete, category create/edit/archive/restore/delete).
  - End to end in headless Chromium against a throwaway database with fictional data, 1366px (light and dark) and 390px: group balance, correction 84,50 → 80,00 € (and its booking in the list), "nothing to book" on the phone, sub-account, duplicate name (server message on the field), refused close (balance ≠ 0), close at 0,00 €, refused delete (account and category with bookings), category rename + cost type, create/delete main and sub, slash check, archived sub blocked from restore, restore of the main, income tree; no horizontal scroll at 390px; no console errors besides the expected 409/422 and a missing `favicon.ico` (older than this package). Found and fixed there: subcategories were not indented past their main category's name.
