# WP-49: Brokerage holdings & market value

|                |                                                                                                                                                                  |
| -------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                                                                         |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                                                |
| **Status**     | todo                                                                                                                                                             |
| **Depends on** | [WP-21](WP-21-money-type.md), [WP-28](WP-28-frontend-shell.md), [WP-38](WP-38-data-export.md), [WP-41](WP-41-account-projection.md), [WP-43](WP-43-balance-history.md), [WP-46](WP-46-savings-plan.md) |

## Goal

Know what my depots are **worth**, not only what I paid in (FR-ACC-4). Every now and then (e.g. at month end) I enter the value of each position from the broker's app on a reporting date; the app keeps the history, shows market value, "eingezahlt" and the gain, and from then on the balance history, total wealth, projection and savings plan use the market value instead of the booked balance. All by hand, no price feeds (C-4). One page "Depot". Rules in [ADR-0011](../adr/0011-brokerage-valuation.md).

## Definition of done

- [ ] **Model** (new module `portfolio`, migration `V?__brokerage_holdings.sql`, ADR-0011 §1): `holding_position`, `holding_valuation`, `holding_valuation_line` as in ADR-0011. Limits: up to 50 positions per depot, ISIN check digit as in WP-46, a position linked to a savings plan ETF takes its name and ISIN as defaults. Deleting a position is only allowed while it has no valuation line (else: archive). Deleting a savings plan ETF that a position links to clears the link (WP-46 shows "n Positionen verknüpft" in the confirm)
- [ ] **Calculation** (pure domain code, ADR-0011 §2): market value at a date (valuation + booked net flows after its date; booked balance before the first valuation), gain in € and %, share of each position in the latest valuation (of the position values, without cash; shares add up to 100,0 % with the largest remainder like `Money.allocate`), change per position since the previous valuation in € and %, derived price per unit. Batch API for many accounts × many month ends in one call (no N+1): booked balances come from one ledger query per request
- [ ] **Uses of the market value:**
  - **Kontostände (WP-43):** brokerage accounts, **Depots** and **Gesamtvermögen** use the market value at each month end. The chart shows the market value as the main line/area and the booked balance ("eingezahlt") as a thin dashed line; the table gets the columns Kurswert and Eingezahlt (for single brokerage accounts and Depots) and marks carried-forward months ("fortgeschrieben seit 31.08.") with a small sign. The hint "ohne Kursentwicklung" is replaced by "Kurswert laut Stichtagen, dazwischen fortgeschrieben". Without any valuation everything stays as it is. The invariant test of WP-43 (last month end = `LedgerQueries.balances(today)`) keeps checking the **booked** balance
  - **Prognose (WP-41):** a brokerage account starts from today's market value instead of the booked balance; flows as before, still no price development ("Start: Kurswert 31.10. fortgeschrieben, ohne Kursentwicklung"). Totals add up as before
  - **Sparplan (WP-46):** start capital default = today's market value of all open private depots ("Kurswert vom 31.10., fortgeschrieben"); the ETF table gets the columns **Ist-%** (share of the linked position in the latest valuation of all private depots, linked positions only) and **Abweichung** (Ist − Ziel, in percentage points)
  - Sidebar and overview keep showing the booked balance labelled "eingezahlt" (unchanged)
- [ ] **API** (+ `api/openapi.yaml`, tag `portfolio`): `GET /portfolio?scope=private|business` → per brokerage account (open ones, plus closed ones with valuations): booked balance today, market value today with basis and `as_of`, gain, latest valuation with lines; `GET/PUT /portfolio/accounts/{id}/positions` (whole list, like WP-46: add, rename, reorder, link ETF, archive; position IDs kept); `GET /portfolio/accounts/{id}/valuations` (history, newest first, with market value, booked balance and gain at each date); `POST /portfolio/accounts/{id}/valuations`, `GET/PUT/DELETE /portfolio/valuations/{id}`; `GET /portfolio/accounts/{id}/valuations/draft?date=` → a form prefilled with the previous valuation's lines and the booked balance at the date. 400 for a non-brokerage account, a date in the future, a duplicate date, a line for an archived position that wasn't in the previous valuation, more than 50 positions. Field messages as in WP-27
- [ ] **Export** (FR-X-4, WP-38): positions, valuations and lines in JSON and CSV; format version bumped, `docs/export/export-format.md` updated, round trip test extended
- [ ] **Page "Depot"** (`/depot`, sidebar entry above "Sparplan"; on the phone via "Mehr"; with more than one depot a picker "Alle Depots" / per depot, scope switch Privat / Geschäftlich only if a business depot exists):
  - **Kopf:** Kurswert (large) with "Stand 31.10.2026" or "fortgeschrieben seit 31.10. (+150,00 € Einzahlungen)", Eingezahlt, Gewinn in € and % (income color if ≥ 0, else expense color). Button **"Stichtag erfassen"**
  - **Verlauf:** chart of the market value over time (one point per valuation, monthly carried forward between them, stepped) with the booked balance as a dashed line; range 12 Monate / 5 Jahre / Alles. Without valuations: empty state "Noch kein Stichtag erfasst – der Kurswert ist bis dahin der eingezahlte Betrag" + "Ersten Stichtag erfassen"
  - **Positionen** (latest valuation): Name (ISIN small), Stück (if given), Kurs (derived), Wert, Anteil (bar), Veränderung seit dem vorherigen Stichtag (€ and %), "Sparplan" badge for linked ones; row "Cash im Depot"; footer = market value of the valuation. "Positionen bearbeiten" (whole list: add, rename, reorder, link to a savings plan ETF, archive)
  - **Stichtage:** list newest first: date, Kurswert, eingezahlt, Gewinn, note; actions bearbeiten, löschen (confirm with date and value)
  - **Stichtag erfassen** (panel from 1200px, sheet below): date (default: last month end if no valuation exists for it, else today), one row per active position prefilled with its previous value and units (value field selected for quick overwrite; "unverändert" hint while not touched), Cash im Depot, note; live sum "Kurswert" and "Gewinn ggü. eingezahlt (X €)" at the bottom; "Position hinzufügen" inline. Saving with an untouched row asks nothing (values may stay the same); a date that already has a valuation opens that one instead
  - Note below: "Kurswerte von Hand erfasst. Zwischen Stichtagen: letzter Kurswert + Ein-/Auszahlungen seitdem. Gewinn = Kurswert − eingezahlt (inkl. Dividenden auf dem Depotkonto), ohne Steuern."
  - Phone: head as a card, chart, positions as rows (name, Wert, Anteil, Veränderung), Stichtage below; "Stichtag erfassen" as a full-height sheet with one input per position (numeric keyboard); no horizontal page scroll
- [ ] Design canvas with the FinanceFlow design system checked with me before building
- [ ] **Tests:** backend: market value before the first valuation = booked; on the valuation date (bookings of that day included); carried forward with deposits and withdrawals after the date; two valuations in one month; sale + transfer out → ~0, final 0 valuation exact; gain € and % (booked ≤ 0 → no %); shares add up to 100,0 % exactly, cash not in the shares; change since previous valuation incl. new and removed positions; derived price; validation (non-brokerage, future date, duplicate date, limits, ISIN, delete position with lines → 400); ETF link and its clearing; batch values for 5 depots × 60 month ends in one ledger query; WP-43 Depots/Gesamtvermögen with market value and the booked-balance invariant unchanged; WP-41 start value; WP-46 start capital and Ist-%; export round trip; frontend: head figures and colors, carried-forward hint, chart with dashed booked line, positions table, valuation form prefill + live sum + save, edit/delete valuation, positions editor, empty state, picker and scope switch, phone layout
- [ ] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal page scroll, no console errors

## Out of scope

- Price feeds, ISIN lookup, importing broker statements or CSVs (C-4)
- Units kept up to date per trade, cost basis per position, realised vs. unrealised gain, FIFO
- Taxes (Abgeltungsteuer, Vorabpauschale, Freistellungsauftrag), fees, TTWROR / IRR
- Price development in the projection (stays "ohne Kursentwicklung"; the savings plan calculator covers growth)
- Valuations of anything that isn't a `brokerage` account (real estate, car, crypto wallets)
- Changing the sidebar/overview balance of a depot to the market value

## Learning goals & concepts

- Keeping an estimate (market value) separate from exact facts (bookings) and combining them at read time
- Sparse snapshots + flows ("carry forward") instead of interpolation or storing every month
- A new module with one-way dependencies and a batch read API so reports don't do N+1 calls
- Largest-remainder allocation for percentages that must add up exactly

## Reading

- [ADR-0011](../adr/0011-brokerage-valuation.md), [ADR-0003](../adr/0003-accounts.md) §11–12, [ADR-0005](../adr/0005-architectural-style.md)
- [WP-41](WP-41-account-projection.md), [WP-43](WP-43-balance-history.md), [WP-46](WP-46-savings-plan.md) (the pages this package changes)

## Log

- 2026-11-18: decisions
  - **Value per position on a reporting date,** units optional; plus cash in the depot. No units maintained per trade.
  - **Positions optionally linked to a savings plan ETF** (WP-46); then the savings plan shows actual vs. target %. Other positions (single stocks, bonds) are fine.
  - **Market value used in:** balance history and total wealth (WP-43), projection start value (WP-41), savings plan start capital (WP-46). Sidebar/overview stay "eingezahlt".
  - **Gain = market value − booked balance** ("eingezahlt"), total and in %, at every reporting date.
  - [ADR-0011](../adr/0011-brokerage-valuation.md) accepted: own module `portfolio`; between reporting dates the market value is carried forward with the booked flows; never a booking.
