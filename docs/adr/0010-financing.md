# ADR-0010: Financing & installments

- **Status:** Accepted
- **Date:** 2026-11-18
- **Related:** FR-PRJ-2, FR-PRJ-1, G4, QA-1, QA-5, QA-12, ADR-0001, ADR-0002, ADR-0003, ADR-0009, WP-41, WP-42, [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7)

## Context

- FR-PRJ-2 / G4: a loan or financing with a known schedule shows up in the projection. Today that's done by hand in Excel.
- Kinds I have or will have: **0 % financing** (phone, furniture), **installment loan with interest** (annuity), **car financing with a balloon payment** (*Schlussrate*), **mortgage** (*Baufinanzierung*: long term, fixed-rate period, special repayments).
- A standing order with an end date (ADR-0009) already covers a constant rate. It can't cover: the **remaining debt** (*Restschuld*), the **last rate** that differs, a **balloon payment**, a **new rate after the fixed-rate period**, and **special repayments** (*Sondertilgung*).
- There is no liability in the accounts model (ADR-0003: `checking | savings | cash | brokerage`, balances derived from bookings).
- Decided with me (WP-42 log): the app computes the schedule from the contract figures; each rate is **one expense booking**, as the bank debits it; after the fixed-rate period an **assumed follow-up rate** is used and marked as an assumption; special repayments can be planned with a date. In the projection, every payment counts **in the month it is due**; the remaining debt is **not** subtracted from the total wealth.

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| Where a financing lives | **Plan object in `planning`** (next to standing orders), producing ordinary expense bookings | Liability account kind `loan` with a negative balance (changes ADR-0003, every report and the wealth figure); only standing orders + a list view (no remaining debt, no interest, no balloon) |
| Schedule input | **Contract figures, app computes** (amount, rate p.a., monthly installment, first due date, optional last due date) | Typing in the bank's schedule (240 rows for a mortgage) |
| Booking a rate | **One expense per payment**, full amount, category of my choice | Interest as expense + principal as transfer (needs a liability account) |
| Interest | **Monthly: remaining × rate / 12**, rounded half-up to cents per period (ADR-0001) | Exact day count (act/365): differs from most German contracts (30/360) and isn't reproducible by hand |
| Last rate / balloon | **Computed:** the last payment pays the rest (remaining + interest) | Entered by hand (drifts from the schedule) |
| Fixed-rate period ends | **Terms versions** (`valid_from`, rate, installment, `assumed` flag) | Projection stops at the end of the fixed-rate period |
| Drift from the bank's figures | **Remaining-debt check** (date + value from the bank statement), schedule restarts from it | Ignore drift; editing past rows |
| Producing bookings | **Same generator, same rules as ADR-0009 §3** (automatic on the due date, catch-up, skip, `book_from`) | Separate job / confirmation step |
| Remaining debt in the total wealth | **Not subtracted**; payments count when due | Net worth = assets − remaining debt (a big jump the day a loan is entered) |

## Decision

### 1. Model (module `planning`)

| Table | Content |
|---|---|
| `financing` | `id`, `name` (1–60), `account` (pays the rates), `category` (expense category, ADR-0004), `principal` (amount at the start, positive `Money`), `first_due_date`, `last_due_date` (optional: last regular payment = balloon / end of term), `book_from` (as ADR-0009 §4), `note` |
| `financing_terms` | `financing`, `valid_from`, `interest_rate` (`numeric(6,3)`, % p.a., ≥ 0), `installment` (positive `Money`), `assumed` (boolean). `UNIQUE (financing, valid_from)`; the first row's `valid_from` = `first_due_date`, `assumed = false` |
| `financing_extra_payment` | `financing`, `due_date`, `amount` (positive `Money`). `UNIQUE (financing, due_date)` |
| `financing_balance_check` | `financing`, `date`, `remaining` (`Money` ≥ 0, from the bank statement). `UNIQUE (financing, date)` |
| `financing_occurrence` | `financing`, `due_date`, `kind` (`installment \| extra`), `status` (`booked \| skipped`), `booking` (nullable). `UNIQUE (financing, due_date, kind)` |

- Account, category, principal and dates are fixed after creation; to change them, delete and recreate (allowed only without booked occurrences) or correct the remaining debt with a check. Terms, extra payments, checks, name and note can be added/changed.
- The same ledger rules as for a captured expense apply (account open, category is an active expense category). Checked on save, and again by `BookingService` when a booking is produced.

### 2. Schedule (computed, nothing stored)

Payment *n* is due on `first_due_date` + *n* months (month-end rule of ADR-0009 §2, always from the anchor). For each due date, in order:

1. **Start value:** `principal` before the first due date; the latest balance check with `date` ≤ the due date resets the remaining debt to its value.
2. **Interest** = remaining × `interest_rate` / 100 / 12, computed in decimal, **rounded half-up to cents** once per period (ADR-0001 §6). 0 % → 0.
3. **Payment** = `installment` of the terms valid on the due date. If remaining + interest ≤ installment, or the due date is `last_due_date`, the payment is **remaining + interest** (last rate, or balloon payment). After that the financing is paid off; no more due dates.
4. **Principal part** = payment − interest; remaining −= principal part. If the installment doesn't cover the interest, the save is rejected ("Rate deckt die Zinsen nicht").
5. **Extra payment** on the same or a later date reduces the remaining debt by its amount (capped at the remaining debt); the installment stays the same, so the term gets shorter.
6. A **skipped** payment doesn't reduce the remaining debt; the interest is still charged (added to the remaining debt).

The schedule is the shared base for the financing page, the monthly overview (ADR-0009 §5, rates in "Kosten") and the projection (WP-41).

### 3. Producing bookings

Exactly as ADR-0009 §3/§4: the generator also books every financing payment and extra payment due ≤ today with `due_date ≥ book_from` and no occurrence row, one transaction each, capture key from `(financing, due_date, kind)`. Amount = the computed payment. Skip and undo as for standing orders. An existing loan is entered with its original contract figures plus a balance check at a recent date, and `book_from` today; the rates it replaces (e.g. a standing order) must be ended by me, the UI says so.

### 4. Projection (extends ADR-0009 §6)

- Upcoming payments and extra payments count as outflows of the paying account **in the month they are due**, with their computed amount (balloon in its month).
- The remaining debt is shown on the financing page only; **Gesamtvermögen / Liquide / Depots stay asset sums** (no subtraction).
- Months whose payments use `assumed` terms are flagged as an assumption in the API and the UI.

## Consequences

- **Positive:**
  - One rule covers all four kinds: 0 % (rate 0), annuity, balloon (`last_due_date`), mortgage (terms versions + extra payments).
  - Balances and reports stay as they are: rates are ordinary expense bookings.
  - Remaining debt, interest and principal per month are visible without Excel.
  - The bank's figures win: a balance check corrects any rounding or day-count drift.
- **Negative / accepted trade-offs:**
  - Principal repayment counts as an expense in the reports (that's how it leaves the account; no liability account).
  - 30/360-style monthly interest can differ from the bank by a few cents per year until the next balance check.
  - Total wealth doesn't show debt. Visible only on the financing page.
  - A financing that already runs as a standing order must be switched over by hand (end the order, set `book_from`).
- **Follow-ups:**
  - WP-42: migration `V5__financing.sql`, schedule calculation, generator extension, API, page "Finanzierungen", projection and overview integration, tests.
  - Glossary: *Finanzierung* (financing), *Rate* (installment), *Schlussrate* (balloon payment), *Restschuld* (remaining debt), *Sondertilgung* (extra payment), *Zinsbindung* (fixed-rate period), *Anschlusszins* (assumed follow-up rate).
  - WP-47 (car cost calculator) can reuse the schedule calculation for candidate cars (without bookings).

## Amendments

- 2026-12-26: **one-off payment** (*Einmalzahlung*, e.g. paying back BAföG in one go). A debt with no monthly rate is a financing with `installment` 0: interest 0, `first_due_date` = `last_due_date`, today or later. The schedule rules of §2 then give exactly one payment, so booking, overview and projection need nothing new. Extra payments and balance checks lower that payment; terms can't be added. A skipped one is due again a month later (§2 rule 6). Not chosen: rows with 0 € until the balloon payment, and a separate table for one-off expenses. The "Alle" list of the standing orders leaves it out, it isn't a monthly cost.
- 2026-12-06 (WP-53, PLAN-2026-12 Q19): **capture toggle**, as in ADR-0009 (amendment of the same day): while capture is off, financings book no payment, skip and undo are refused and hidden, and payments up to today are `not_booked`. The schedule, the remaining debt and the debt chart don't depend on it. Switching on books from that day on.
