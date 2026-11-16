# WP-28: Frontend shell & components

|                |                                                                                                          |
| -------------- | -------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                 |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                        |
| **Status**     | done                                                                                                     |
| **Depends on** | [WP-17](WP-17-design-system.md), [WP-19](WP-19-project-skeleton.md), [WP-27](WP-27-backend-crud-auth.md) |

## Goal

App frame based on the design system: navigation, layout (mobile + desktop), shared components, German formatting.

## Definition of done

- [x] Responsive shell with navigation
- [x] Component set from WP-17 implemented
- [x] App reachable end to end in the dev environment (no login in the MVP)

## Log

- 2026-11-16: Built.
  - **Shell** (`src/app/`): sidebar from 900px up (main screens, "Verwaltung" with accounts, categories, migration, version at the bottom), below that a fixed bottom bar with Übersicht, Buchungen, capture FAB, Auswertung (expenses + income), Mehr. The mobile "Mehr" page lists everything without a tab of its own (WP-18 open point 2). Skip link, document title per page, 404 page.
  - **Routes**: German paths `/`, `/buchungen`, `/ausgaben`, `/einnahmen`, `/konten`, `/kategorien`, `/migration`, `/mehr`; placeholder pages name the WP that builds them.
  - **Capture**: `useCapture().openCapture()` opens one app-wide sheet (native `<dialog>`: bottom sheet on phones, centered panel on desktop); WP-37 fills in the form.
  - **Theme**: follows `prefers-color-scheme` via `data-theme` on `<html>`; no in-app toggle in the MVP.
  - **Components** (`src/components/`): Amount, KindBadge, CategoryChip, Tag, Button/ButtonLink, Field + Input/Select/AmountInput, Segmented, Card, Meter, Legend, Sheet, PageHeader, Empty/Loading/Error states, Icon. Tables and list rows stay plain `ff-table`/`ff-rows` markup. Charts follow with WP-31.
  - **Formatting** (`src/lib/format.ts`): signed amounts with a typographic minus (income `+`, expense `−`, transfer/correction unsigned, neutral by value), dates `15.11.2026`, day headings `So, 15.11.2026`, month names.
  - Added dev dependency `@testing-library/user-event`; test setup now registers RTL cleanup and polyfills `<dialog>` for jsdom.
  - Verified: `npm run check` and 61 tests green; dev setup (DB + `spring-boot:run` + Vite) serves the SPA routes and `/api/system/info` through the proxy. Checked in headless Chromium at 1280px (sidebar) and 390px (bottom bar).
