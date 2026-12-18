# ADR-0009: Standing orders & recurring items

- **Status:** Accepted
- **Date:** 2026-11-18
- **Related:** FR-OV-1, FR-OV-2, FR-PRJ-1, QA-5, QA-12, ADR-0002, ADR-0003, ADR-0005, WP-35, WP-39, [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7)

## Context

- FR-OV-1/FR-OV-2: recurring income and expenses, and standing orders between my own accounts (main account → emergency fund, annual-costs sub-account, fun money, brokerage), each with amount, interval and start/end.
- ADR-0002 already settled the shape: a standing order is a **template that produces ordinary bookings** (transfer, income or expense). Balances and reports only read bookings (`account_movement`), and that stays so.
- The bank executes the real standing orders. FinanceFlow mirrors them; I don't want to confirm each one, only fix the rare one that didn't happen.
- Wanted on top: one **overview page** per account: net income at the top, costs and transfers as separate groups, what's left at the bottom. Later the **projection** (FR-PRJ-1) builds on the same data.
- Almost every item runs on a fixed day of the month or year. Some fall on the 29th–31st.
- The app runs on a home server that can be down for a day or two (updates, power). No booking may be lost or created twice (QA-12).

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| Recurrence rule | **Fixed intervals:** monthly, quarterly, half-yearly, yearly | RRULE (RFC 5545): a rule language for cases I don't have; weekly (no such item) |
| Day 29–31 in short months | **Last day of the month** | Skip the month; move to the 1st of the next month |
| Producing bookings | **Automatically on the due date** | Proposed as "due", confirmed by me (a click for every item every month) |
| Not executed | **Skip an occurrence** (button) | Delete the booking only (a later run would create it again) |
| When the generator runs | **On app start and once a day**, catching up everything due up to today | Live/real-time job; only when a page is opened (reports via API would see a stale state) |
| Amount changes | **Amount versions with a valid-from date** | Edit in place (an increase known in May can't be entered before July; projection wrong until then) |
| Overview & projection | **Computed on request, nothing stored** | Persisted projection table (one more thing to keep in sync; data volume is tiny) |
| Yearly costs in the overview | **At their real due date**; paid from the annual-costs sub-account if I choose so | Spread as 1/12 per month (hides when money actually leaves) |
| Transfer to the annual-costs sub-account | **Own standing order with the amount I set; the app shows a recommendation next to it** | Amount computed by the app (no control); no recommendation (I have to add it up myself) |

## Decision

### 1. Model (new module `planning`)

A new hexagonal module **`planning`** (ADR-0005) owns standing orders, the overview and later the projection. It writes bookings only through the ledger's public API (`BookingService`), like the migration module does.

| Table | Content |
|---|---|
| `standing_order` | `id`, `name` (required, 1–60 chars), `kind` (`income \| expense \| transfer`), `account`, `to_account` (transfers only), `category` (not for transfers), `interval` (`monthly \| quarterly \| half_yearly \| yearly`), `anchor_date` (first due date; defines the day, and for yearly the month), `end_date` (optional, inclusive), `book_from` (see §4), `note` |
| `standing_order_amount` | `standing_order`, `valid_from`, `amount` (positive `Money`, ADR-0001). `UNIQUE (standing_order, valid_from)`; the first row's `valid_from` = `anchor_date` |
| `standing_order_occurrence` | `standing_order`, `due_date`, `status` (`booked \| skipped`), `booking` (nullable). `UNIQUE (standing_order, due_date)` |

- Only the **amount** is versioned. Changing account, category, interval or day = end the order and create a new one. Keeps the versioning to one column.
- The same rules as for a captured booking apply (ADR-0002 to ADR-0004): category kind matches, transfer between two different accounts, same scope, etc. Checked when the order is saved, and again by `BookingService` when a booking is produced.

### 2. Due dates

- Due date *n* = `anchor_date` + *n* × interval (1, 3, 6, 12 months), **always computed from the anchor**, never from the previous due date. If the anchor day doesn't exist in that month, the **last day of the month**: anchor 31.01. → 28.02. (29.02. in leap years) → 31.03. → 30.04.
- Due dates after `end_date` don't exist.
- "Today" is the date in `Europe/Berlin` from an injected `Clock`.

### 3. Producing bookings

- A generator runs **on app start and daily shortly after midnight**. It books every due date ≤ today with `due_date ≥ book_from` that has **no occurrence row yet**, oldest first. So a server that was down for three days catches up on the next start.
- Per occurrence, **one transaction**: `BookingService.create(...)` with the amount valid at the due date and the due date as booking date, plus the occurrence row (`booked`, booking id). The capture key (WP-35) is derived from `(standing_order, due_date)`, and the occurrence row is `UNIQUE`: a retry or a second instance can't create a second booking.
- The produced booking is an **ordinary booking**: editable, deletable, in every report. Its origin is the occurrence row; `booking` itself gets no new column (ledger doesn't know about planning).
- **Skip:** an occurrence (past or upcoming) can be marked `skipped`. If it was already booked, the booking is deleted in the same transaction. Deleting a produced booking directly in the transaction list has the same effect: the occurrence row stays, so the generator never creates it again.
- **Undo a skip:** removes the `skipped` row and books the occurrence right away (amount valid at its due date), in one transaction.
- A booking that fails a ledger rule (e.g. account closed, category archived) is **not** booked and no occurrence row is written. The overview shows the order with the error; the next run tries again after I fix it.

### 4. `book_from`: no bookings in the past

A new order whose anchor lies in the past must not book its history: those bookings already exist (migration or manual capture). `book_from` defaults to the creation date; due dates before it are never booked, only shown (and used by the projection only from today onward anyway).

### 5. Overview (computed)

Per **top-level account** and month (default: current month), computed on every request from the standing orders, nothing stored:

| Section | Content |
|---|---|
| **Net income** | Income orders into the account |
| **Costs** | Expense orders from the account |
| **Transfers** | Transfer orders from the account to other accounts |
| **Left** | Net income − costs − transfers |

- **Skipped** occurrences are shown struck through and don't count in any sum.
- Each item appears in the month it is **actually due** (with its date and the amount valid then). A yearly insurance shows up once, in its month.
- **Yearly costs via the annual-costs sub-account:** whether a yearly cost goes through the sub-account is decided by its **account**: if the order is paid from the sub-account, it isn't a cost of the main account. The main account's overview then shows only the monthly transfer to the sub-account.
- **Recommendation for transfers into an account:** for every transfer order into account X, the overview also shows a recommended monthly amount = Σ over expense orders paid from X of (amount × occurrences per year) / 12, using the amounts valid today. It is **displayed only**, set apart visually; every sum uses the actual amount of the transfer order. Generic, so it works for the annual-costs sub-account without a special flag.
  - **Amended 2026-12-07 (WP-55):** the generic rule recommended an amount for my fun-money account (it pays a monthly subscription) and none for the annual-costs account (my yearly costs are debited from the main account and transferred back from the sub-account when due). Now one account is **marked** as the annual-costs account (`account.annual_costs_reserve`, at most one); only transfers into it get a recommendation, and it counts **every expense order not ended today with an interval other than monthly, on any account**.
- Past months show what the orders say, not what was booked; the booked truth is in the reports.

### 6. Projection (FR-PRJ-1, later)

Settles the open "computed vs. persisted" question (QA-5): **computed**. Current balance from `account_movement` + upcoming occurrences of the standing orders (amount versions included, skipped ones excluded). The `planning` module's "occurrences for a date range" use case is the shared base for overview and projection.

## Consequences

- **Positive:**
  - Balances and reports stay as they are: they only see ordinary bookings.
  - No confirmation step; the only manual action is the rare "didn't happen".
  - Double bookings are impossible by structure (`UNIQUE` + capture key), also after a crash between steps.
  - A known increase can be entered early; overview and projection are right immediately.
  - Overview and projection can't drift from the data, because they are recomputed every time.
- **Negative / accepted trade-offs:**
  - A booked occurrence's booking can be edited freely; the order doesn't notice. Intended: the booking is the truth.
  - Changing anything other than the amount means ending the order and starting a new one.
  - The overview shows plan, not reality. Differences are visible only by comparing with the reports.
  - If the server is down at midnight, bookings appear only at the next start. Fine for monthly items.
- **Follow-ups:**
  - WP-39: migration `V4__standing_orders.sql`, `planning` module, generator, use cases, overview query, tests.
  - UI package (`claude`): overview page, order form with amount history, skip button, recommendation display → WP-40.

## Amendments

- 2026-12-18: **name and amount editable in place.** `PUT /standing-orders/{id}` also takes `name` and `amount` (both optional, absent = unchanged). A new amount becomes an amount version on the next due date after today, so the versioning of §1 stays as it is and bookings already created keep their amount. A rename doesn't touch bookings already created either (their note keeps the old name). Account, category, interval and day still mean end and create a new one.
- 2026-12-06 (WP-53, PLAN-2026-12 Q19): **capture toggle.** While "Buchungen in FinanceFlow erfassen" is off, standing orders are planning data only: the generator books nothing, skip and undo are refused (`409 CAPTURE_DISABLED`) and hidden. Overview and projection keep working from the plan. The switch acts as a global floor on §4: the effective `book_from` is the later of the order's own and *tomorrow* (off) or *the day it was last switched on* (on). So due dates up to today are `not_booked` while off (the projection shows no "not booked" warning for them), and switching on never books the months Money Manager delivered meanwhile; what is due on that day is booked right away. The stored `book_from` doesn't change.
- 2026-11-18 (WP-40): `standing_order.name` added. The screen design shows a name and a separate note; `note` alone couldn't carry both.
  - ADR-0005: add the `planning` module to the module table and dependency diagram.
  - Glossary: "Dauerauftrag" also covers recurring income/expenses; add "Ausführung" (occurrence), "Aussetzen" (skip).
