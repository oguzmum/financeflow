# WP-40: Frontend: standing orders

|                |                                                                                          |
| -------------- | ---------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                 |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                        |
| **Status**     | todo                                                                                     |
| **Depends on** | [WP-39](WP-39-standing-orders.md), [WP-28](WP-28-frontend-shell.md), [WP-37](WP-37-frontend-capture.md) |

## Goal

The screens for standing orders and recurring items (FR-OV-1, FR-OV-2), built from the approved [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) on top of the WP-39 API. Rules and wording come from [ADR-0009](../adr/0009-standing-orders.md).

## Definition of done

- [ ] **Navigation:** route `/dauerauftraege` ("Daueraufträge") in the desktop sidebar below "Auswertung"; on the phone reached via "Mehr" (tab active there). Detail at `/dauerauftraege/:id`
- [ ] **Monthly overview** (design "Main" / "Mobile"), per top-level account and month (default: current month, `‹ ›` to step):
  - Summary card: Netto − Kosten − Überträge = Frei verfügbar, meter and legend
  - Sections Einnahmen, Kosten, Überträge with their sums; per row day, name, category chip (or target account for transfers), interval, status (`geplant` / `gebucht` / `Ausgesetzt`), amount valid on the due date, upcoming amount change as a hint ("ab 01.01.2027: 860,00 €")
  - Skipped occurrences struck through, not counted in any sum
  - Recommendation on transfer orders into an account (dashed "Empfehlung" tag) and the side card for that account (balance, actual vs. recommended transfer, "Zahlt daraus" list, sum per year); displayed only, never part of a sum
  - "Geplante Änderungen" card: amount versions with `valid_from` in the future
  - **Booking errors** (ADR-0009 §3): an order whose booking failed a ledger rule shows a warning tag on its row plus the server's German message, with a link to the order
  - Table from 900px, `ff-rows` below; on the phone, tapping a row opens a sheet with "Diesen Monat aussetzen" / "Rückgängig" and "Dauerauftrag öffnen"
- [ ] **All orders list:** next to the monthly view (tab or switch "Monat / Alle"), every order of the account incl. ended ones: name, kind, interval, day, current amount, end date; ended ones in a collapsible section like closed accounts (WP-29). Without it, an ended order can't be found again
- [ ] **Create** ("Dauerauftrag anlegen"): side panel from 1200px, sheet below (same as WP-29). Fields: kind (segmented), name, account (from / to for transfers), category (expense/income tree; not for transfers), interval, first execution (anchor date), amount, last execution (optional), note. If the first execution lies before today: hint "Ausführungen vor heute werden nicht gebucht" (`book_from`, ADR-0009 §4). Client checks mirror the contract (name 1–60 chars, amount > 0, two different accounts, end ≥ start); server messages shown on the field
- [ ] **Detail** (design "Detail"): header with kind · account · interval/day · since; fixed fields read-only with the hint "zum Ändern beenden und neu anlegen"; editable end date and note; amount history table (`aktuell` / `geplant` tags) with "Betragsänderung hinzufügen" (valid from + amount); occurrences: next 3 and last 6, grouped Geplant / Vergangen, with Aussetzen / Rückgängig
- [ ] **End / delete:** "Beenden" sets the end date (date picker, default today); "Löschen" needs a second click ("Wirklich löschen?"), the server decides whether it's allowed and its message is shown
- [ ] **Skip / undo:** skipping a booked occurrence says that its booking gets deleted (confirmation by second click); undo books right away. After either, overview, bookings, accounts and reports are refetched
- [ ] **Origin in the booking list:** a booking produced by a standing order shows a "Dauerauftrag" badge in the list (WP-37) and in its edit panel, linking to the order; via the origin lookup from WP-39 (ledger stays unaware of planning)
- [ ] One `Idempotency-Key` per opened form for create and amount change, as in capture (WP-37)
- [ ] Empty states: no orders for this account ("Noch keine Daueraufträge" + create button); month without items
- [ ] Verified: `npm run check`, `npm run build`, frontend tests (overview sums incl. skipped, recommendation display, create incl. past-anchor hint, amount change, skip/undo, end/delete, origin badge); end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Backend, API contract, generator: [WP-39](WP-39-standing-orders.md)
- Account projection (FR-PRJ-1): WP-41
- Changing kind, account, category, interval or day of an existing order (ADR-0009 §1: end and create a new one)
- Comparing plan with reality (what was really booked) beyond the status column

## Learning goals & concepts

- Showing computed views (plan) next to stored truth (bookings) without mixing them up
- Displaying a value that must not be summed (recommendation) so it can't be mistaken for one

## Reading

- [ADR-0009](../adr/0009-standing-orders.md), [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7)
- WP-29 and WP-37 logs (panel/sheet pattern, idempotency in forms)

## Log

- 2026-11-18: specified
  - **Name field:** the design shows a name ("Miete") and a separate note ("Wohnung Lindenstraße"); ADR-0009 only had `note`. Added a required `name` (1–60 chars) to `standing_order` (ADR-0009 §1, WP-39).
  - **API in WP-39:** endpoints and `openapi.yaml` belong to WP-39; this package only uses them (like WP-37 on WP-35).
  - **Create in a panel/sheet**, as for accounts. Not in the design; same fields as the detail page, all editable, with the `book_from` hint for a past first execution.
  - **Extras on top of the design:** booking-error display, a list of all orders incl. ended ones, and the origin badge in the booking list (needs an origin lookup in WP-39).
- 2026-11-18: spec done
  - Two artboards added to the [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7): "Alle Aufträge, Fehler, Anlegen" (Monat/Alle switch, ended orders collapsible, error banner + row tag, create panel with the `book_from` hint) and "Herkunft in der Buchungsliste" (badge in the list, origin box with link in the edit panel). Reviewed: matches what I had in mind. Phone: create as a sheet, list as `ff-rows`, no extra artboard.
  - Ready for implementation together with WP-39 (sub-agents, after the remaining packages are specified).
