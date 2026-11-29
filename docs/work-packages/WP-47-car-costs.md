# WP-47: Car cost calculator

|                |                                                                                                                                   |
| -------------- | --------------------------------------------------------------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                                                                          |
| **Phase**      | 7 · Build: frontend, CRUD, deploy                                                                                                 |
| **Status**     | done                                                                                                                              |
| **Depends on** | [WP-21](WP-21-money-type.md), [WP-28](WP-28-frontend-shell.md), [WP-42](WP-42-financing.md)                                       |

## Goal

Compare **many** candidate cars before buying one (FR-CAR-1…3), the way I do it: dozens of offers with their vehicle data (price, consumption, tank/battery, power, boot …), most of them with the same standard purchase terms, some with a dealer's own offer. The app computes the **full cost per month** (incl. loss in value and interest) and what **leaves the account per month** for every car, so the list can be sorted and filtered by it; up to 4 selected cars are compared side by side with the breakdown by cost type. One page "Autokosten". Cars, custom fields and the comparison parameters are stored; all results are **computed on request** in the backend. A pure calculator: no link to bookings, standing orders or financings.

## Definition of done

- [x] **Model** (module `planning`, migration `V?__car_costs.sql`):
  - `car_comparison_settings` (exactly one row, created by the migration):
    - Usage and prices: `km_per_year` (integer 1 000–100 000, default 15 000), `holding_months` (12–180, default 72), `fuel_price` (€/l, `numeric(6,3)`, default 1,800), `electricity_price` (€/kWh, `numeric(6,3)`, default 0,350), `opportunity_rate` (% p.a., `numeric(5,2)`, 0–15, default 0)
    - **Standard purchase** (used by every car without its own offer): `default_acquisition` (`cash` / `financing`, default `financing`), `default_down_payment_percent` (0–100, default 20), `default_interest_rate` (% p.a., default 3,990), `default_term_months` (6–120, default 48), `default_balloon_percent` (of the price, 0–90, default 35), `default_resale_percent` (estimated value after the holding period, % of the price, 0–100, default 40). Percentages with one decimal, stored as ‰ like WP-46
  - `car_candidate`:
    - Identity: `id`, `make` (1–40), `model` (1–60), `variant` (optional, 1–60), `dealer` (optional, 1–60), `offer_url` (optional, http(s)), `condition` (`new` / `used`), `first_registration` (year-month, used only), `mileage_km` (used only), `archived` (boolean), `note` (optional). No unique name: the same model from two dealers is two cars. Shown as "make model variant"
    - Vehicle data (all optional unless needed for the cost): `power_hp`, `transmission` (`manual` / `automatic`), `body` (`small` / `compact` / `sedan` / `estate` / `suv` / `van` / `coupe` / `convertible` / `other`), `tank_liters` (combustion and plug-in), `battery_kwh` (net, electric and plug-in), `boot_liters`
    - Cost data: `price` (offer price incl. extras, `Money` > 0), `drive` (`combustion` / `electric` / `plugin_hybrid`), `fuel_consumption` (l/100 km, one decimal, required for combustion and plug-in), `electric_consumption` (kWh/100 km, one decimal, required for electric and plug-in), `electric_share_percent` (plug-in only, 0–100), `insurance_per_year`, `tax_per_year`, `maintenance_per_year` (maintenance, tyres, inspection; all `Money` ≥ 0)
    - `acquisition` (`standard` / `cash` / `financing` / `leasing`, default `standard`) and the fields of the chosen kind:
      - `standard`: none, the terms come from the settings at calculation time (changing the standard recalculates every such car); optional `resale_value` override
      - `cash`: `resale_value` (optional, else the standard %)
      - `financing`: `down_payment`, `interest_rate` (% p.a., `numeric(6,3)`, ≥ 0), `term_months` (6–120), `balloon` (`Money` ≥ 0, 0 = no balloon), `installment_override` (optional, the rate from the offer), `resale_value` (optional, else the standard %)
      - `leasing`: `special_payment` (Sonderzahlung), `monthly_rate`, `term_months` (6–60), `km_limit_per_year`, `excess_km_price` (€/km, `numeric(5,3)`), `fees` (transfer, registration, return; one `Money`)
      - Fields of the other kinds are `NULL`; a `CHECK` per kind enforces it
  - `car_cost_item`: `candidate`, `name` (1–40), `amount_per_year` (`Money` ≥ 0), `position`. Free extra cost lines (parking, ADAC, wallbox …), up to 10 per car
  - **Custom fields:** `car_custom_field` (`id`, `name` 1–30 unique case-insensitive, `kind` `number` / `text`, `unit` optional 1–10, `position`), up to 20; `car_custom_value` (`candidate`, `field`, `number_value` or `text_value` 1–100). For data the fixed fields don't cover (e.g. "Anhängelast kg", "Farbe", "Garantie Jahre"). Deleting a field deletes its values (confirm with the number of affected cars)
- [x] **Calculation** (pure domain code, `BigDecimal`, amounts rounded half-up to cents **once** per shown value, ADR-0001 §6). Months of use `M` = `holding_months`, for leasing `term_months`:
  - **Standard** resolves to the settings: cash with resale % × price, or financing with down payment = down % × price, rate, term, balloon = balloon % × price, resale % × price (each amount rounded to cents once). The result says which terms were used ("Standard: 20 % an, 3,99 %, 48 M, 35 % Schlussrate")
  - **Range** (shown, not a cost): tank / fuel consumption × 100, battery / electric consumption × 100, plug-in both ("95 + 642 km"); empty if the data is missing
  - **Energy per month** = `km_per_year` / 12 / 100 × consumption × price. Plug-in: electric share × electric consumption × electricity price + (1 − share) × fuel consumption × fuel price
  - **Fixed per month** = (insurance + tax + maintenance + extra lines) / 12, each shown as its own line
  - **Cash:** loss in value = price − resale value; opportunity interest = price × `opportunity_rate` × M / 12 (simple interest on the money paid up front)
  - **Financing:** loan = price − down payment. Installment = `installment_override`, else the annuity with balloon `R = (L·q^T − B)·m / (q^T − 1)` with `m` = rate / 12, `q = 1 + m` (0 % → `(L − B) / T`), rounded half-up to cents. Interest = sum of the interest of the **ADR-0010 §2 schedule** (same code as WP-42, `last_due_date` = month T, so the last payment is the balloon incl. rest). Loss in value = price − resale value; opportunity interest = down payment × rate × M / 12. If `term_months` ≠ `holding_months`: hint "Laufzeit ≠ Haltedauer: Zinsen der ganzen Laufzeit eingerechnet"
  - **Leasing:** leasing cost = special payment + monthly rate × T + fees + excess km (`max(0, km_per_year − km_limit_per_year)` × T / 12 × `excess_km_price`); no loss in value, no resale; opportunity interest = special payment × rate × T / 12
  - **Full cost per month** = (loss in value or leasing cost + interest + opportunity interest) / M + fixed per month + energy per month. **Cost per km** = full cost per month × 12 / `km_per_year`
  - **Per month from the account** (cash flow while paying): cash → fixed + energy; financing → installment + fixed + energy (plus one-off: down payment, balloon); leasing → monthly rate + fixed + energy (plus one-off: special payment + fees; excess km at the end)
  - Breakdown by cost type (FR-CAR-2), each per month: Wertverlust / Leasing, Zinsen, Entgangene Zinsen (only if rate > 0), Versicherung, Steuer, Wartung & Reifen, Energie, each extra line by name. The lines add up to the full cost per month (cent remainder on the largest line, largest remainder like `Money.allocate`)
  - Validation: financing with installment ≤ first month's interest → 400 "Rate deckt die Zinsen nicht"; balloon ≥ loan → 400; down payment > price → 400. A standard that is invalid for a car (e.g. balloon % ≥ 100 − down %) is rejected when the settings are saved
  - Performance: the list with 500 cars computes in < 300 ms (schedules are ≤ 120 months each)
- [x] **API** (+ `api/openapi.yaml`): `GET/PUT /car-costs/settings`; `GET/PUT /car-costs/fields` (custom fields as a whole list, like WP-46); `GET /car-costs/candidates?archived=` → every car with its data, custom values and the **key figures** (full cost per month, from the account per month, per km, range, acquisition actually used, hints), so the client sorts and filters; `POST /car-costs/candidates`, `GET/PUT/DELETE /car-costs/candidates/{id}` (PUT replaces the car incl. extra lines and custom values), `POST /car-costs/candidates/{id}/duplicate` (copy, variant + " (Kopie)"); `GET /car-costs/comparison?ids=…` (1–4 ids) → per car additionally one-off amounts, breakdown lines, installment; `POST /car-costs/preview` takes an unsaved car and returns key figures + breakdown (live preview in the form). Field messages on 400 as in WP-27
- [x] **Page "Autokosten"** (`/autokosten`, sidebar entry below "Sparplan"; on the phone via "Mehr"):
  - **Vergleichsparameter** (collapsible card at the top, collapsed shows a one-line summary): km/Jahr, Haltedauer, €/l, €/kWh, Alternativzins %; **Standard-Erwerb**: Bar / Finanzierung, Anzahlung %, Zins, Laufzeit, Schlussrate %, Restwert %. Saved on change (debounced), list recalculates
  - **Autoliste** (the main view, FR-CAR-1): table, one row per car: checkbox, Fahrzeug (make model variant, dealer small below, link icon to the offer), Zustand (neu / gebraucht + EZ and km), Antrieb, Preis, Verbrauch, Tank / Akku, Reichweite, PS, Erwerb (badge "Standard" or "Eigenes Angebot: Finanzierung/Leasing/Bar"), **Vollkosten / Monat** (bold), vom Konto, €/km. Column chooser: every fixed field and every custom field can be shown/hidden, plus the order of the columns. Click on a header sorts (again: reverse); default sort Vollkosten ascending; cheapest row marked
  - **Filter** bar: search (make, model, variant, dealer, note), Antrieb, Karosserie, Zustand, Erwerb (Standard / eigenes Angebot), Preis von–bis, Vollkosten bis. Count "12 von 31 Autos". Columns, sort and filters live in the URL; the column choice is also remembered per browser (localStorage, as a convenience)
  - Row actions: bearbeiten, duplizieren, archivieren / wiederherstellen, löschen (plain confirm). Archived cars via filter "Archivierte zeigen"
  - **Vergleich** (FR-CAR-3): select 2–4 cars → "Vergleichen (3)" opens the side-by-side view (`/autokosten/vergleich?ids=…`): one column per car; rows Vollkosten / Monat (large; cheapest highlighted, difference to the cheapest below), pro km, monatlich vom Konto, einmalig (Anzahlung / Sonderzahlung / Schlussrate with month), stacked breakdown bar (chart palette, same order everywhere), the breakdown lines, then the vehicle data and custom fields with the best value per row marked where "best" is clear (lower price/consumption/cost, higher range/boot/power). A 5th checkbox is disabled with the hint "höchstens 4"
  - **Form** (panel from 1200px, sheet below): Fahrzeug (make with suggestions from existing cars, model, variant, dealer, offer link, condition with EZ/km for used), Fahrzeugdaten (power, transmission, body, tank and/or battery by drive, boot), Antrieb & Verbrauch (segmented control; fields of the chosen drive only), Erwerb (segmented control **Standard** / Bar / Finanzierung / Leasing; Standard shows the terms used read-only with "eigenes Angebot eintragen"; the others show their fields, computed installment with "Rate aus Angebot übernehmen"), Laufende Kosten (insurance, tax, maintenance per year, extra lines), Eigene Felder (one input per custom field; "Felder verwalten" opens the field list), note; live preview at the bottom (full cost per month, from the account, breakdown bar). "Speichern & nächstes" keeps the panel open with make, dealer and the running costs prefilled, for entering many cars in a row
  - Note below the list and the comparison: "Schätzung: Restwert, Verbrauch und Preise sind Annahmen. Entgangene Zinsen einfach verzinst, ohne Steuern."
  - Empty state "Noch keine Autos" + "Auto hinzufügen"; filter without hits: "Kein Auto passt zu den Filtern" + "Filter zurücksetzen"
  - Phone: parameters collapsed; sort and filter as a sheet; one compact card per car (name, dealer, key data in one line, Vollkosten large, vom Konto, checkbox); selecting 2–4 shows a sticky "Vergleichen" bar; comparison as one card per car below each other with the same rows; no horizontal page scroll
- [x] Design canvas with the FinanceFlow design system checked with me before building: [screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7), artboards "WP-47: Autoliste (Desktop)", "WP-47: Vergleich 3 Autos (Desktop)", "WP-47: Auto bearbeiten, eigenes Angebot (Desktop)", "WP-47: Autoliste (Handy)"
- [x] **Tests:** backend: energy for each drive (plug-in mix), range, standard terms resolved from the settings (and a settings change recalculates), annuity with and without balloon against a bank offer (cents exact), 0 % financing, installment override, leasing with and without excess km, opportunity interest 0 and > 0, breakdown lines add up to the full cost exactly, cost per km, validation (kind fields `NULL`/required per `CHECK`, rate ≤ interest, balloon ≥ loan, down payment > price, invalid standard, max 10 extra lines, max 20 custom fields, unique field name), custom field delete cascades, duplicate, comparison with 1–4 ids (5 → 400), 500 cars < 300 ms; frontend: sort per column incl. custom fields, filters and count, column chooser, URL state, select max 4 → compare, drive/acquisition switch shows the right fields, Standard read-only terms, live preview, "Speichern & nächstes", empty and no-hit states, phone cards and compare bar
- [x] Verified: `npm run check`, `npm run build`, backend and frontend tests; end to end in headless Chromium against a throwaway database with fictional data at 1366px (light and dark) and 390px, no horizontal page scroll, no console errors

## Out of scope

- Comparing with the actual costs of my current car from the bookings (the current car can be entered as a normal candidate)
- Turning a candidate into a financing (WP-42) or standing orders; effect on the projection (WP-41)
- Computing the Kfz-Steuer from CO₂/engine, insurance quotes, fuel price feeds, resale value estimates (C-4)
- Price increases over time (energy, insurance), inflation, taxes on the opportunity interest, compound opportunity interest
- Importing cars (CSV) or pulling data from car portals by URL; inline editing in the list
- Per-car km or holding period; wallbox / home vs. public charging split (one mixed €/kWh)
- Company car (geldwerter Vorteil), selling costs, leasing end damage assessment

## Learning goals & concepts

- Total cost of ownership vs. cash flow: why a cash purchase looks cheap per month and isn't
- Annuity with a balloon payment, and reusing one schedule calculation (ADR-0010) instead of a second formula
- Opportunity cost as an explicit, optional assumption
- Modelling a sum type (standard / cash / financing / leasing) in one table with `CHECK` constraints vs. one table per kind
- User-defined fields (EAV light: field definitions + typed values) and sorting by them
- Defaults resolved at read time vs. copied on write

## Reading

- [ADR-0001](../adr/0001-money-representation.md) §6–7 (round once, allocation), [ADR-0010](../adr/0010-financing.md) §2 (schedule)
- ADAC Autokosten-Rechner (for the cost types and as a plausibility check)

## Log

- 2026-11-18: decisions
  - **Full cost + cash flow:** main figure = full cost per month over the holding period (price + interest − resale + running costs); "monatlich vom Konto" shown next to it. Only that makes cash, financing and leasing comparable.
  - **Acquisition kinds:** cash, financing (down payment, rate, term, optional balloon; computed with the ADR-0010 schedule) and leasing (special payment, rate, term, km limit, excess km price). Resale value is an estimate I enter.
  - **Drives:** combustion, electric and plug-in hybrid (with electric share); one mixed €/kWh.
  - **Pure calculator,** no actual costs from the bookings; the current car is just another candidate.
  - **Comparison parameters global and stored:** km/year, holding period, fuel and electricity price for all candidates, so the comparison is fair. Leasing uses its own term.
  - **Opportunity interest optional:** global "Alternativzins" (default 0 %), simple interest on the money paid up front; own breakdown line only if > 0.
  - No new ADR: ADR-0001 (rounding), ADR-0005 (module `planning`) and ADR-0010 (schedule) cover it.
- 2026-11-18: change after the first design: I compare a lot of cars, not three
  - **List as the main view** with vehicle data (price, consumption, tank/battery, range, power, boot …), sortable, filterable, column chooser; side-by-side comparison only for 2–4 selected cars.
  - **Fixed vehicle fields plus custom fields** (number or text, up to 20) that can be shown as list columns.
  - **Standard purchase in the settings** (cash or financing with %, rate, term, balloon %, resale %); each car uses it unless it has its own dealer offer (cash, financing or leasing). Standard is resolved at calculation time, so changing it recalculates all such cars.
  - **Entry by form + duplicate**, with "Speichern & nächstes"; no CSV import, no inline editing.
  - Make/model/variant/dealer replace the unique name: the same model from two dealers is two cars.
- 2026-11-18: spec done
  - [Screen design](https://claude.ai/artifact/LLxge1HP7aLMtGSCqMVwP7) (car list with standard purchase and filters, comparison of 3 cars incl. vehicle data, edit panel with own dealer offer and custom fields, list on the phone) reviewed and approved. Implemented by sub-agents together with the remaining packages.
- 2026-11-25: done
  - Module `planning` (domain `CarCost`, `CarCandidate`, `CarAcquisition` as a sealed type per kind, `CarSettings`, `CarCustomField`; jOOQ repository; `CarCostService`; `/car-costs` API), migration `V13__car_costs.sql` (single-row `car_comparison_settings`, a `CHECK` per drive and per acquisition kind, extra lines and custom values cascade on delete). Everything is computed on request; nothing computed is stored.
  - Financing reuses the ADR-0010 schedule of WP-42 (annuity with balloon, 0 %, override); breakdown lines are allocated with the largest remainder, so they add up to the full cost to the cent. If the financing term differs from the holding period, the interest of the whole term counts and a hint says so.
  - Deviations from the spec:
    - A car in the API is `{id, data, keyFigures}` (`data` = the input as stored) instead of the input fields flattened next to the figures.
    - Resale value can't exceed the price; the kind (number/text) of a stored custom field can't be changed (delete and re-create it).
    - Fields of the other drive or of `new` (EZ, km) are dropped silently on save instead of a 400.
    - Cash purchases list the price as a one-off "Kaufpreis bei Kauf", like the down payment of a financing.
    - Cost per km is whole cents (shown as "0,41 €"); the plug-in's electric share is a whole percent; custom number values are `numeric(14,2)`.
    - The phone's compare bar shows from the first selected car (comparing one car is allowed by the API).
    - Car costs aren't part of the data export (same as financing and the savings plan); they don't reference categories, so the `CategoryReferences` port of WP-45 is unchanged.
  - Sidebar: "Autokosten" below "Sparplan" and above "Wunschliste" (the provisional last place of WP-48 is fixed); on the phone under "Mehr" → "Planung". Column choice is remembered in the browser (`ff.carCosts.columns`) and in the URL with sort and filters; the comparison's "Bearbeiten" opens the form in the list via `?edit=<id>`.
  - Verified: `./mvnw verify` green (incl. `npm run check`, `npm run build`, Vitest, ArchUnit/Modulith); backend tests for every calculation and validation rule in the DoD incl. 500 cars < 300 ms; frontend tests for the model (sort per column incl. custom fields, filters, URL state, columns, best values, form parsing) and the pages (sort, filters and count, column chooser, max 4 → compare, drive/acquisition fields, Standard read-only, live preview, "Speichern & nächstes", server field errors, custom fields, parameters autosave, empty and no-hit states, phone cards and compare bar, comparison table and cards, navigation). End to end in the app's Chromium pane against a throwaway PostgreSQL with fictional cars at 1366px light and dark (list, form with own financing and computed rate, comparison of 3 cars) and 390px (cards, compare bar, comparison cards): no horizontal scroll, no console errors. Fixed there: units overlapping the values in the parameter and form inputs, and a too-wide cost column on the phone cards.
