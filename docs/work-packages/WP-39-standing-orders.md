# WP-39: Standing orders & recurring items

|                |                                                                                                                   |
| -------------- | ----------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                            |
| **Phase**      | 6 · Build: core logic                                                                                             |
| **Status**     | todo                                                                                                              |
| **Depends on** | [WP-05](WP-05-transfers.md), [WP-21](WP-21-money-type.md), [WP-35](WP-35-transaction-write-model.md)              |

## Goal

Model recurring transfers, income and expenses (FR-OV-1, FR-OV-2) as templates that produce ordinary bookings (ADR-0002: "a template with source, target, amount and interval that produces ordinary transfer (or expense) bookings"). This is the base for the account projection (FR-PRJ-1).

## Definition of done

- [ ] Standing order model: name, kind (income / expense / transfer), account(s), category (not for transfers), amount, interval, start date, optional end date, note. All invariants from WP-04/05 apply to the bookings it produces
- [x] Decided and documented in [ADR-0009](../adr/0009-standing-orders.md) (accepted):
  - [x] **Recurrence rule:** fixed set of intervals (monthly, quarterly, half-yearly, yearly, maybe weekly) vs. RRULE (RFC 5545). Plus: what happens on day 29–31 in short months
  - [x] **Bookings:** created automatically on the due date, or proposed as "due" and confirmed by me (the bank executes the order; FinanceFlow only mirrors it)
  - [x] **Catch-up:** what happens when the app was down on a due date (no booking lost, none created twice)
  - [x] **Skip:** an occurrence that wasn't executed can be marked as skipped and is never created again (also when its booking is deleted)
  - [x] **Changes over time:** an amount change from a given date: edit in place, or end the old version and start a new one (temporal validity). Bookings already created stay as they are
- [ ] A due date never produces two bookings, even with a retry or two instances (e.g. `UNIQUE (standing_order_id, due_date)`, like `capture_key` in WP-35)
- [ ] A produced booking is an ordinary booking (editable, deletable, in all reports) and knows its origin
- [ ] Use cases: create, edit, end, delete a standing order; skip an occurrence; list upcoming occurrences for a date range (needed by the projection later)
- [ ] REST endpoints + `api/openapi.yaml` for everything WP-40 needs: list orders per account (incl. ended), get one with amount versions and occurrences (next 3, last 6), create, edit end date/note, add amount version, end, delete, skip/undo an occurrence, monthly overview, and the current booking error per order (ADR-0009 §3)
- [ ] Origin lookup: for given booking ids, which standing order (and due date) produced them. Lives in `planning`; ledger and `GET /bookings` stay unchanged
- [ ] Monthly overview, computed on request (nothing stored): net income at the top, then costs (expenses) and transfers as separate groups, and what's left (FR-OV-1, FR-OV-2). Items appear in the month they're actually due, not spread over 12 months
- [ ] Yearly costs: a yearly expense can be marked as paid from the annual-costs sub-account. Then it's booked there, and the main account's overview shows only the monthly transfer to that sub-account
- [ ] Recommended transfer: for the annual-costs sub-account the overview shows a recommendation (sum of the marked yearly costs / 12) next to the actual standing order. All calculations use the actual amount; the recommendation is only shown, set apart visually
- [ ] Tests: date arithmetic (month end, leap year, start/end edges), idempotency, catch-up, invariants; time comes from an injected `Clock`. Reviewed by Claude

## Out of scope

- UI (overview page, form, skip button): [WP-40](WP-40-frontend-standing-orders.md), built from the [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7)
- Projection of balances (FR-PRJ-1), installments (FR-PRJ-2)

## Learning goals & concepts

- Recurrence rules: own small enum vs. RFC 5545 RRULE, and where month-end rules bite
- Temporal validity / effectivity: versioned templates vs. in-place edits
- Idempotent scheduled jobs and catch-up after downtime
- Testing time-dependent code with an injected `Clock`

## Reading

- Martin Fowler: _Recurring Events for Calendars_
- Martin Fowler: _Temporal Patterns_ (Effectivity, Temporal Property)
- RFC 5545 §3.3.10 (RRULE), only to see what a full rule language costs

## Log

- 2026-11-18: first decisions
  - **Recurrence rule: fixed intervals.** Almost everything runs on a fixed day of the month; RRULE would be a rule language for cases I don't have.
  - **Bookings: created automatically** on the due date. The bank executes the order anyway; FinanceFlow mirrors it without a confirmation step.
  - **Not executed: skip button.** If an occurrence didn't happen, I mark it as skipped instead of confirming every one that did.
  - **Wanted: overview page.** Everything recurring on one page: net income at the top, then costs and transfers separately, what's left at the bottom.
- 2026-11-18: more decisions
  - **Changes over time: versions with a valid-from date.** "From 01.07.: 900 €" can be entered in May; bookings until June keep 800 €, and the projection is right immediately.
  - **Month end: last day of the month.** A standing order on the 31st books on 28/29.02., 30.04. etc.
  - **Overview and projection are views, not data.** Computed from the standing orders on every request, nothing stored. Settles the backlog's "computed vs. persisted" question for FR-PRJ-1: computed.
  - **Yearly costs at their real date.** No monthly share; either paid from the annual-costs sub-account (then the overview shows the transfer to it) or booked from the main account on its actual date.
- 2026-11-18: catch-up and annual-costs transfer
  - **Catch-up: no live job needed.** On start and once a day the app books everything due up to today that isn't booked or skipped yet. Server down for three days → the three days are booked on the next start. Bookings of the past must be stored (balances and reports read only bookings; single bookings must be editable and skippable); only overview and projection are pure computation.
  - **Annual-costs transfer: actual vs. recommended.** The monthly transfer to the annual-costs sub-account is an ordinary standing order with the amount I set; that amount is what every calculation uses. The app also shows a recommendation (sum of the marked yearly costs / 12) next to it, in another color.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (desktop overview, order detail, phone) reviewed: matches what I had in mind. From it into ADR-0009: skipped occurrences don't count in sums; a skip can be undone (books right away); overview per top-level account.
  - ADR-0009 accepted. Owner now `claude`: implemented by sub-agents together with the remaining packages once they're specified.
- 2026-11-18: changes from specifying WP-40
  - **Name field:** `standing_order.name` (required) added; the design has a name and a separate note.
  - **API belongs here:** endpoints and `openapi.yaml` are part of this package, plus an origin lookup (booking → standing order) for the badge in the booking list.
