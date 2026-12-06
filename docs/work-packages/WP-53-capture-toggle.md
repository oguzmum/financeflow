# WP-53: Capture behind a feature toggle

|                |                                                                                       |
| -------------- | ------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                              |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                     |
| **Status**     | in progress                                                                           |
| **Depends on** | [WP-37](WP-37-frontend-capture.md), [WP-39](WP-39-standing-orders.md), [WP-42](WP-42-financing.md) |

## Goal

Nobody can create bookings in FinanceFlow by accident while Money Manager is the source. The code stays and can be
switched on again. Plan and decisions: [PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md) (Q18–Q21).

## Definition of done

- [x] Toggle "Buchungen in FinanceFlow erfassen" as a **switch in the app** (table `capture_setting`, `V16`, default **off**), read by the frontend via `GET /system/info` (`capture`), changed with `PUT /system/capture`
- [x] Off: no capture button in the sidebar, no FAB on the phone (four tabs), no "Buchung erfassen" in the empty states (overview, bookings, statistics); they point to the import instead
- [x] Off: the API refuses `POST`/`PUT`/`DELETE /bookings`, balance corrections and skip/undo of occurrences and financing payments with `409 CAPTURE_DISABLED`; the booking list and drill-down are read-only, "Saldo korrigieren" is gone
- [x] Off: **no automatic bookings** from standing orders and financings; occurrence/payment buttons hidden; overview, projection, schedule and debt chart keep working from the plan data
- [x] Switching on books from that day only, never the months Money Manager delivered meanwhile
- [x] On: everything behaves as before (existing tests run with the toggle on)
- [x] Requirements (FR-TX-1…3, QA-11), ADR-0009 and ADR-0010 note the toggle; `openapi.yaml`
- [ ] Checked by me in the browser

## Decisions

| # | Question | Decision |
| --- | --- | --- |
| Q18 | What is blocked | Capture, edit and delete of bookings |
| Q19 | Standing orders, financings | Planning data only: no bookings, occurrence buttons hidden |
| Q20 | Where the switch lives | In the database, switched in the app |
| Q21 | Categories, accounts | Management stays as it is |
| — (mine) | Balance corrections | Blocked too: a correction is a booking, and Money Manager delivers its own |
| — (mine) | Split tool / category merge (WP-45) | Allowed: category management (Q21). The next import of a month maps its rows again |
| — (mine) | The import | Always allowed; it is the way bookings come in |
| — (mine) | Where the switch is shown | Card on the Import page (reachable from sidebar and "Mehr") |
| — (mine) | Switching on again | Due dates before the day it is switched on are never booked (global floor on `book_from`, ADR-0009 amendment); what is due that day is booked right away |
| — (mine) | Until the server answered | Capture counts as off, so no button shows up only to fail |

## Out of scope

- Removing any capture code.

## Log

- 2026-12-06: Implemented.
  - **Backend:** `V16__capture_setting.sql` (one row, `enabled`, `enabled_since`, off). `ledger.CaptureSettings` (state, switch, `requireEnabled()` → `CAPTURE_DISABLED`, 409) publishes `CaptureSettingChanged`. Guards in `BookingsController` (create/update/delete), `AccountsController.correctBalance`, `StandingOrderService`/`FinancingService` (skip/undo). `planning.BookingWindow`: bookable from tomorrow (off) or from `enabled_since` (on); the jOOQ repositories apply it to every loaded order and financing (`bookingNotBefore`), so generator, overview, projection and API agree. The generator does nothing while off and runs after the switch is committed. `GET /system/info` has `capture`, `PUT /system/capture` switches.
  - **Frontend:** `useSystemInfo`/`useCaptureEnabled`/`useSetCaptureEnabled` (`app/systemInfo.ts`). Off: sidebar button and FAB hidden (bottom bar with four tabs), empty states point to the import, booking list and drill-down read-only, no "Saldo korrigieren", no Aussetzen/Rückgängig, notice on the standing order and financing pages, "Gebucht ab: —, Erfassung aus". Switch card on the Import page.
  - **Tests:** `CaptureToggleIT` (7: switch and system info; off refuses capture/edit/delete/correction; off keeps master data and the split tool; on as before; off books no standing order and shows `not_booked`; switching on books from that day only; financing off and on), `SystemInfoControllerTest`, `RecurringImportIT` runs with capture off. Frontend: shell, booking list, accounts, standing orders, import switch (+7). Fake API answers `/system/info` with capture on by default.
