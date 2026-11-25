# ADR-0011: Brokerage holdings & market value

- **Status:** Accepted
- **Date:** 2026-11-18
- **Related:** FR-ACC-4, FR-ACC-3, FR-ETF-1, C-4, ADR-0001, ADR-0003 §11–12, ADR-0005, WP-41, WP-43, WP-46, WP-49

## Context

- ADR-0003 §11–12: a `brokerage` account holds **cash flows only** (deposits are transfers, dividends income); its balance means "eingezahlt", not market value. Holdings and market value become **separate entities that reference a `brokerage` account**, without migrating MVP data.
- FR-ACC-4: holdings and market value over time, **entered by hand** (C-4: no price feeds).
- Decided with me (WP-49 log): I enter the **value per position on a reporting date** (*Stichtag*, e.g. month end), units optional; positions can be linked to an ETF of the savings plan (WP-46); market value replaces the booked balance in the balance history and total wealth (WP-43), as the projection's start value (WP-41) and as the savings plan's start capital (WP-46); gain = market value − booked balance.
- The reports are monthly, but I won't enter a valuation every month. Between two reporting dates money still moves in (savings plan), so "last value carried forward" would be wrong by the deposits since.

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| What is entered | **Valuation per reporting date:** one value in € per position (+ optional units), plus the cash in the depot | Units kept up to date per trade + price per date (every savings plan execution needs units); one total per depot (no positions, no actual vs. target split) |
| Where it lives | **New module `portfolio`** (positions, valuations), small hexagonal core like `planning` | In `ledger` (mixes estimated values into the module of exact bookings); in `planning` (it's actual data, not a plan) |
| Market value between reporting dates | **Last valuation + booked net flows of the account after its date** ("fortgeschrieben") | Last valuation carried unchanged (wrong by every deposit since); linear interpolation (invents price moves, needs a later value) |
| Before the first valuation | **Booked balance** (as today) | No value / gap in the chart |
| Gain | **Market value − booked balance** of the account (net deposits incl. dividends booked to it) | Cost basis per position (extra data to maintain per trade) |
| Market value vs. bookings | **A separate figure, never a booking.** The difference to the booked balance is shown as "Kursgewinn", not written as a correction | Correction booking per valuation (ADR-0002 corrections would turn price moves into ledger entries and break "eingezahlt") |

## Decision

### 1. Model (module `portfolio`)

| Table | Content |
|---|---|
| `holding_position` | `id`, `account` (an open or closed `brokerage` account), `name` (1–60, unique per account case-insensitive), `isin` (optional, validated as in WP-46), `savings_plan_etf` (optional reference to WP-46's ETF, unique per account), `archived` (boolean), `position` |
| `holding_valuation` | `id`, `account`, `valuation_date` (not in the future), `cash` (`Money`, may be negative for a debit balance, default 0), `note`. `UNIQUE (account, valuation_date)` |
| `holding_valuation_line` | `valuation`, `position`, `value` (`Money` ≥ 0), `units` (optional, `numeric(18,6)` > 0). `UNIQUE (valuation, position)` |

- A valuation's **market value** = sum of its line values + `cash`. A position without a line in a valuation counts as 0 there (e.g. sold).
- A valuation is "as of the end of `valuation_date`": bookings dated on that day are already in it.
- Price per unit is derived (`value / units`, shown with 4 decimals), never stored.

### 2. Market value at a date `d` (pure domain code)

- `v` = the account's latest valuation with `valuation_date ≤ d`.
- None → market value(`d`) = booked balance(`d`) and `estimated = false`, `basis = booked`.
- Else → market value(`d`) = `v`.market value + (booked balance(`d`) − booked balance(`v.valuation_date`)), `basis = valuation`, `as_of = v.valuation_date`, `carried_forward = d > v.valuation_date`.
- **Gain**(`d`) = market value(`d`) − booked balance(`d`); in % of the booked balance (none if booked ≤ 0).
- Groups (Depots, Gesamtvermögen) are sums of their accounts' values.
- Selling out works without special cases: the transfer of the sale proceeds out of the depot includes the gain, so the booked balance drops by the proceeds and the carried-forward market value goes to about 0; a final valuation with value 0 makes it exact. "Save valuation with all 0" is offered when the depot account is closed.

### 3. Module dependencies (extends ADR-0005)

- `portfolio → ledger` (public API: account lookup, booked balance at a date) and `portfolio → planning` (read: ETF list for the optional link).
- `reporting`, `planning` (projection, savings plan) ask `portfolio`'s public API for the market value of a set of accounts at given dates; one call per request, not per month.
- `export` reads the `portfolio` tables read-only like the others.

## Consequences

- Positive:
  - Nothing in the ledger changes; "eingezahlt" stays exact, the market value is a clearly separate estimate.
  - Sparse valuations still give a plausible monthly value: deposits show up in the month they happen, price moves when I enter them.
  - Total wealth over time becomes realistic without touching any booking.
- Negative / accepted trade-offs:
  - Price moves between two valuations land entirely in the month of the later valuation (a step, not a curve).
  - Withdrawals and sales are only right if the money moving out of the depot is booked; a sale inside the depot (position → cash) needs a valuation to show up.
  - Gain includes dividends booked as income on the depot account and doesn't know taxes or fees.
- Follow-ups:
  - ADR-0005: add modules `planning` (ADR-0009 follow-up) and `portfolio` to the module table and diagram.
  - Glossary: Position, Stichtag / Bewertung, Kurswert, eingezahlt, Kursgewinn; update "Depotwert".
  - WP-41, WP-43, WP-46: use the market value as specified in WP-49.
