# WP-42: Financing & installments

|                |                                                                                                                                   |
| -------------- | --------------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                 |
| **Status**     | done                                                                                                                              |
| **Depends on** | [WP-39](WP-39-standing-orders.md), [WP-40](WP-40-frontend-standing-orders.md), [WP-41](WP-41-account-projection.md), [WP-21](WP-21-money-type.md) |

## Goal

Loans and financings with a known schedule show up in the projection (FR-PRJ-2, G4): 0 % financing, installment loans with interest, car financing with a balloon payment, mortgages with a fixed-rate period and special repayments. The app computes the schedule from the contract figures, books each payment as an ordinary expense and shows the remaining debt. Rules in [ADR-0010](../adr/0010-financing.md). Backend and UI in one package, like WP-41.

## Definition of done

- [x] **Model** (module `planning`, migration `V10__financing.sql`): `financing`, `financing_terms`, `financing_extra_payment`, `financing_balance_check`, `financing_occurrence` as in ADR-0010 §1, with the `UNIQUE` constraints
- [x] **Schedule calculation** (ADR-0010 §2), pure domain code with an injected `Clock`: due dates from the anchor with the month-end rule; monthly interest half-up to cents; last rate / balloon = remaining + interest; terms versions; extra payments shorten the term; balance checks reset the remaining debt; skipped payments add the interest; rejected if the installment doesn't cover the interest
- [x] **Bookings:** the WP-39 generator also books financing payments and extra payments (ADR-0010 §3): automatic on the due date, catch-up, `book_from`, capture key from `(financing, due_date, kind)`, skip/undo, booking errors shown like for standing orders. Origin lookup (WP-39) also returns financings, so the booking list badge reads "Finanzierung" and links to it
- [x] **Use cases:** create, edit name/note, delete (only without booked occurrences; server message otherwise), add/edit/delete terms version (future ones only), add/delete extra payment (future ones only), add balance check, skip/undo a payment, get schedule
- [x] **API** (+ `api/openapi.yaml`): `GET/POST /financings`, `GET/PATCH/DELETE /financings/{id}` (detail incl. terms, extra payments, checks, remaining today, payoff date, total interest), `GET /financings/{id}/schedule` (one row per payment: due date, kind, payment, interest, principal, remaining after, status `planned | booked | skipped`, `assumed`), sub-resources for terms, extra payments, checks, skip/undo. `Idempotency-Key` on create, as in WP-35
- [x] **Projection (WP-41):** payments and extra payments count as outflows of the paying account in the month they are due (balloon in its month); months with `assumed` terms flagged (`assumed: true` per month row) and shown with a hint "ab MM/JJJJ mit angenommenem Anschlusszins"; Gesamtvermögen / Liquide / Depots unchanged (no debt subtracted)
- [x] **Monthly overview (WP-39/40):** the month's payments appear under "Kosten" of the paying account with a "Finanzierung" tag and link
- [x] **Page "Finanzierungen"** (`/finanzierungen`, sidebar entry below "Prognose"; phone via "Mehr"):
  - List: name, account, current rate, remaining debt today, progress bar (paid share of the principal), payoff date or "Zinsbindung bis …"; paid-off financings in a collapsible section
  - Create (panel from 1200px, sheet below): name, paying account, category, principal, interest rate % p.a. (0 allowed), monthly installment, first payment, optional last payment ("Schlussrate am"), optional "Ende Zinsbindung" + assumed follow-up rate (creates the `assumed` terms version), note; for an existing loan "Restschuld heute laut Bank" (balance check) and the hint "Läuft die Rate schon als Dauerauftrag? Den bitte beenden." Live preview: payoff date, balloon, total interest
  - Detail: summary (remaining today, payoff date, total interest, next payment); line chart of the remaining debt (assumption part dashed); schedule table Monat, Rate, Zins, Tilgung, Restschuld, Status (balloon and extra payments highlighted, assumed rows marked), years collapsible for long terms; terms history; extra payments; balance checks; skip/undo per payment
  - Empty state "Noch keine Finanzierungen" + create button
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-42: Finanzierungen, Anlegen", "Finanzierung Detail (Baufinanzierung)", "Auto mit Schlussrate (Handy)"
- [x] **Tests:** backend: 0 % financing, annuity against a known bank schedule (cents exact), balloon payment, last rate smaller than the installment, month-end due dates, terms change mid-term (incl. `assumed`), extra payment shortens the term, balance check resets, skipped payment adds interest, installment ≤ interest rejected, idempotent generator / catch-up, projection outflows and assumption flag, overview entry; frontend: create with live preview, schedule table, skip/undo, assumption marking, empty state
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal scroll, no console errors

## Out of scope

- Liability accounts and net worth with debt (ADR-0010: not chosen)
- Splitting a payment into interest expense and principal transfer
- Variable-rate loans, interest-only periods, *KfW* repayment-free start years, payout in tranches (*Bereitstellungszinsen*)
- Typing in or importing the bank's schedule
- What-if comparisons (e.g. "what if I pay 5 % extra per year"); the car calculator (FR-CAR) is WP-47
- Changing account, category, principal or start of an existing financing

## Learning goals & concepts

- Annuity loans: interest/principal split, why the last rate differs, balloon payments
- Rounding per period vs. at the end (ADR-0001) and why a bank statement wins over the calculation
- One computed schedule feeding three read models (financing page, overview, projection)

## Reading

- [ADR-0010](../adr/0010-financing.md), [ADR-0009](../adr/0009-standing-orders.md) §2–§4, §6
- Any annuity calculator / your own loan contract's *Tilgungsplan* as test data

## Log

- 2026-11-18: decisions
  - **Kinds:** 0 % financing, installment loan with interest, car with balloon payment, mortgage. One model must cover all four.
  - **Plan object in `planning`**, not a liability account. Rates are bookings, remaining debt is computed.
  - **Remaining debt not subtracted from the total wealth.** Only if it's subtracted in the month it's due: that's the payments themselves (each rate, the balloon in its month). So the projection counts payments when due, and the remaining debt stays on the financing page.
  - **Contract figures, app computes** the schedule; a remaining-debt check from the bank statement corrects drift.
  - **One expense per rate**, as the bank debits it; interest/principal only in the schedule.
  - **Fixed-rate period:** assumed follow-up rate, marked as an assumption in schedule and projection.
  - **Special repayments:** one-off, with date and amount; the rate stays, the term gets shorter.
  - Also settled while specifying: interest = remaining × rate / 12 per month (30/360-like), half-up per period; skipped payment adds interest; rates appear under "Kosten" in the monthly overview; own page "Finanzierungen". → [ADR-0010](../adr/0010-financing.md) (Proposed).
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (list + create panel with live preview, mortgage detail with schedule and assumption, car with balloon payment on the phone incl. its effect on the projection) reviewed and approved. ADR-0010 accepted. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: built
  - **Backend** (module `planning`, migration `V10__financing.sql`): `financing`, `financing_terms`, `financing_extra_payment`, `financing_balance_check`, `financing_occurrence` (trigger: a deleted booking turns its occurrence into `skipped`, as in ADR-0009). `FinancingSchedule` (domain) computes the plan from the contract figures exactly as ADR-0010 §2; `FinancingService` recomputes after every change in the same transaction. The booking generator books due payments and extra payments (catch-up, `book_from` = day of creation, capture key from financing, due date and kind; booking errors stored like for standing orders). Origin lookup, monthly overview ("Kosten", tag "Finanzierung") and projection (outflows when due, `assumed` per month) use the same computed schedule.
  - **API:** as specified, plus `POST /financings/preview` (same body as create, nothing stored) for the live preview. `BookingOrigin` and `OverviewItem` got optional `financingId`, `financingName`/`paymentKind`, `balloon`; `standingOrderId` is optional there now (additive). `ProjectionMonth.assumed` is optional.
  - **Page "Finanzierungen"** (`/finanzierungen`, sidebar below "Prognose", phone via "Mehr" → Planung): list (table / phone rows) with rate, remaining debt, progress bar and end or "Zinsbindung bis …", paid-off ones in "Abbezahlt (n)"; create panel from 1200px (sheet below) with live preview; detail with summary, remaining-debt chart (assumption dashed, extra payments marked), contract (name/note editable), terms, extra payments, balance checks ("Restschuld abgleichen"), schedule by year (collapsible; balloon, extra and assumed rows marked) with Aussetzen / Rückgängig (phone: row sheet). Booking list badge "Finanzierung" links to the financing; the monthly overview lists payments under "Kosten" with the financing's skip/undo.
  - **Decisions:**
    - "Ende Zinsbindung" + follow-up rate creates an `assumed` terms version from the first due date after that date, with the same installment.
    - Terms changes and extra payments only after today; a terms version is edited by deleting and adding it again. Balance checks only up to today. An extra payment after the payoff date is rejected.
    - Payments before `book_from` are shown as "vor Buchungsbeginn" (`not_booked`), like standing orders.
    - Rule code `INSTALLMENT_TOO_LOW` for an installment that doesn't cover the interest; more than 1200 payments is rejected too.
    - Column `check_date` instead of `date` in `financing_balance_check` (reserved word).
    - Bookings made by a financing are left out of the projection's Ø variable spending, so they don't count twice.
    - The standing-orders page shows the month view when an account has financing payments but no orders.
  - Verified: `./mvnw verify` green; backend tests (schedule: 0 %, annuity cents-exact, balloon, smaller last rate, month-end due dates, terms change incl. `assumed`, extra payment shortens the term, balance check resets, skipped payment adds interest, installment ≤ interest rejected; API: create/idempotency/rules, preview, existing loan with check, generator catch-up and idempotency, origins, skip/undo, in-use delete, terms/extra/check/patch/delete, projection outflows and assumption flag, overview entry); frontend tests (model, list, empty state, create with live preview and Idempotency-Key, server rule on its field, detail with assumption marking, collapsible years, skip/undo, delete refused, overview entry and skip, booking origin badge, projection "Annahme" and hint). End to end in the app's Chromium pane against a throwaway database with fictional data at 1366px (light and dark) and 390px (light and dark): list, create with live preview on the phone, detail, skip of a booked payment (booking gone) and undo (booked again), booking badge and link, overview, projection outflows; no horizontal scroll, no console errors. Fixed there: summary figures stacked into one column on the phone; the standing-orders page showed its empty state although the month had financing payments.
