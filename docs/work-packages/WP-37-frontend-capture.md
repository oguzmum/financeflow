# WP-37: Frontend: quick capture & transaction list

|                |                                                                             |
| -------------- | --------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                    |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                           |
| **Status**     | done                                                                               |
| **Depends on** | [WP-28](WP-28-frontend-shell.md), [WP-35](WP-35-transaction-write-model.md) |

## Goal

The screens used every day: capture on the phone, browse and edit transactions (FR-TX-1…4).

## Definition of done

- [x] Quick-capture form, mobile-first: amount keypad, recent/favourite categories, sensible defaults; < 15 s per entry (QA-11)
- [x] Transfer capture
- [x] Transaction list with filter, search, edit, delete
- [x] Online-only (WP-36 dropped); "save" is safe against double taps and retries as designed in WP-35

## Log

- 2026-11-16: Built.
  - **Capture** (`features/bookings/CaptureForm.tsx`, in the app-wide sheet from WP-28): kind switch, hero amount with decimal keypad and autofocus, the five most-used categories of the last 90 days as chips (from `GET /bookings`, no extra endpoint) plus "Alle Kategorien …" as a grouped select, account (last used one remembered per device), date (today), note. After saving, the sheet closes and a notice shows kind and amount. Measured in the browser: saving takes about 0.1 s, so the 15 s of QA-11 come down to typing.
  - **Transfer**: Von → Nach; a missing or identical target account is a field error, and nothing is sent.
  - **Double taps and retries** (QA-12): one `Idempotency-Key` per opened form, kept across retries; the save button is disabled while a request runs. With no answer from the server, the message says to just save again. `CAPTURE_KEY_REUSED` (the first attempt arrived, the form was changed since) explains that and starts a new key.
  - **List** (`BookingsPage.tsx`): search (debounced), period, account (closed ones included) and category filters, day groups, cursor paging with "Weitere laden". Table from 900px, stacked `ff-rows` below (WP-18 open point 4). Corrections show `+`/`−` by direction.
  - **Edit/delete** (`EditBooking.tsx`): side panel from 1200px, sheet below; also changes the kind; corrections keep their kind and get a direction switch. Delete needs a second click ("Wirklich löschen?"). Closed accounts and archived categories of the booking stay selectable.
  - Deviation from WP-18: no private/business switch on the list, since `GET /bookings` has no scope filter; the account filter covers it for now.
  - Fix outside the package: `SpaForwardingController` also forwarded `/assets/**` (Vite's JS, CSS, fonts) to `index.html`, so the app served from the jar was a blank page; only the Vite dev server hid it. `assets` is now excluded, with a test.
  - Verified: `./mvnw verify` green; 85 frontend tests (form logic, capture incl. a retry with the same key, list, edit, delete). End to end in headless Chromium against a throwaway database with fictional data: capture expense and transfer on 390px, edit, delete and search on 1366px, light and dark, no console errors.
