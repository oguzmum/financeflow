# Work packages

Each package is sized for 1–2 evenings. **Owner** `me` = I build it to learn (Claude tutors/reviews); `claude` = Claude implements, I review.
Status: todo / in progress / done / dropped / deferred (P2). Update the status here **and** in the package file.

## Next up

| For me                                                                                                                                                                                               | For Claude                                                                                                                                |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| MVP done (2026-11-18). Now: **[WP-39](WP-39-standing-orders.md)** standing orders | [WP-39](WP-39-standing-orders.md) + [WP-40](WP-40-frontend-standing-orders.md) + [WP-41](WP-41-account-projection.md) + [WP-42](WP-42-financing.md) + [WP-43](WP-43-balance-history.md) + [WP-44](WP-44-statistics.md) + [WP-45](WP-45-category-restructuring.md) + [WP-46](WP-46-savings-plan.md) + [WP-47](WP-47-car-costs.md) + [WP-48](WP-48-wishlist.md) + [WP-49](WP-49-brokerage-holdings.md) (implemented 2026-11-29) |

## Critical path to the MVP

```
WP-01/02 → WP-04 → WP-05/06/07/34 → WP-09 → WP-11/12 → WP-19 → WP-20 → WP-21 → WP-35 → WP-37 ─┐
                                                      WP-16 → WP-22/23 → WP-24 → WP-25 → WP-31 ─┼→ WP-33 (cutover)
                                                                    WP-15 → WP-32 (backups!) ──────┘
```

## All packages (MVP)

| WP                                            | Title                                                  | Owner    | Phase | Depends on                 | Status        |
| --------------------------------------------- | ------------------------------------------------------ | -------- | ----- | -------------------------- | ------------- |
| [WP-01](WP-01-refine-requirements.md)         | Refine requirements & MVP scope                        | `me`     | 1     | —                          | done          |
| [WP-02](WP-02-profile-csv-export.md)          | Profile the Money Manager export                       | `me`     | 1     | —                          | done          |
| [WP-03](WP-03-quality-attribute-scenarios.md) | Quality attribute scenarios                            | `me`     | 1     | WP-01                      | done          |
| [WP-04](WP-04-domain-model.md)                | Ubiquitous language & domain model                     | `me`     | 2     | WP-01, WP-02               | done        |
| [WP-05](WP-05-transfers.md)                   | Model transfers between own accounts                   | `me`     | 2     | WP-04                      | done          |
| [WP-06](WP-06-money-representation.md)        | ADR: Money representation & rounding                   | `me`     | 2     | WP-04                      | done          |
| [WP-07](WP-07-category-evolution.md)          | Category model & evolution                             | `me`     | 2     | WP-04, WP-02               | done          |
| [WP-08](WP-08-import-identity.md)             | Migration identity & re-runnability                    | `me`     | 2     | WP-02, WP-04               | dropped       |
| [WP-09](WP-09-er-diagram.md)                  | ER diagram for the MVP schema                          | `me`     | 2     | WP-05, WP-06, WP-07, WP-34 | done          |
| [WP-10](WP-10-architecture-options.md)        | Architecture & tech-stack options paper                | `claude` | 3     | WP-03                      | done          |
| [WP-11](WP-11-adr-architectural-style.md)     | ADR: Architectural style & module boundaries           | `me`     | 3     | WP-10, WP-04               | done          |
| [WP-12](WP-12-adr-tech-stack.md)              | ADR: Tech stack                                        | `me`     | 3     | WP-10, WP-11               | done          |
| [WP-13](WP-13-c4-diagrams.md)                 | C4 context & container diagrams                        | `me`     | 3     | WP-11, WP-12               | done          |
| [WP-14](WP-14-adr-authentication.md)          | ADR: Authentication                                    | `me`     | 3     | WP-12, WP-01               | deferred (P2) |
| [WP-15](WP-15-adr-backup.md)                  | ADR: Backup & restore                                  | `me`     | 3     | WP-13                      | done          |
| [WP-16](WP-16-import-pipeline-design.md)      | Migration pipeline design & sequence diagram           | `me`     | 4     | WP-07, WP-11               | done          |
| [WP-17](WP-17-design-system.md)               | Design system artifact                                 | `claude` | 5     | WP-01                      | done          |
| [WP-18](WP-18-mvp-screen-design.md)           | MVP screen designs                                     | `claude` | 5     | WP-17, WP-16               | done          |
| [WP-19](WP-19-project-skeleton.md)            | Project skeleton, tooling, CI, dev environment         | `claude` | 7     | WP-12, WP-11               | done          |
| [WP-20](WP-20-schema-migrations.md)           | MVP schema migrations                                  | `me`     | 6     | WP-09, WP-19               | done          |
| [WP-21](WP-21-money-type.md)                  | Money type & German formatting                         | `me`     | 6     | WP-06, WP-19               | done          |
| [WP-22](WP-22-csv-parser.md)                  | Money Manager CSV parser (adapter)                     | `me`     | 6     | WP-02, WP-16, WP-21        | done          |
| [WP-23](WP-23-category-mapping.md)            | Category & account mapping logic                       | `me`     | 6     | WP-07, WP-20               | done          |
| [WP-24](WP-24-import-commit.md)               | Import: staging, dedup & commit                        | `me`     | 6     | WP-16, WP-22, WP-23        | done          |
| [WP-25](WP-25-reporting-queries.md)           | Reporting queries                                      | `me`     | 6     | WP-20, WP-24               | done          |
| [WP-26](WP-26-api-contract.md)                | API contract for the MVP                               | `me`     | 6     | WP-11, WP-18, WP-35        | done          |
| [WP-27](WP-27-backend-crud-auth.md)           | Backend: CRUD endpoints & wiring                       | `claude` | 7     | WP-26, WP-20               | done          |
| [WP-28](WP-28-frontend-shell.md)              | Frontend shell & components                            | `claude` | 7     | WP-17, WP-19, WP-27        | done          |
| [WP-29](WP-29-frontend-master-data.md)        | Frontend: accounts & categories management             | `claude` | 7     | WP-28                      | done          |
| [WP-30](WP-30-frontend-import-wizard.md)      | Frontend: import wizard                                | `claude` | 7     | WP-28, WP-24               | done          |
| [WP-31](WP-31-frontend-income-expenses.md)    | Frontend: income & expenses views (private + business) | `claude` | 7     | WP-28, WP-25               | done          |
| [WP-32](WP-32-production-deployment.md)       | Deployment & backups                                   | `claude` | 7     | WP-15, WP-27, WP-28        | done          |
| [WP-33](WP-33-mvp-acceptance.md)              | Migration, cutover & acceptance                        | `me`     | 6     | WP-30, WP-31, WP-32, WP-37 | done          |
| [WP-34](WP-34-accounts-model.md)              | Accounts model: types, hierarchy, balances             | `me`     | 2     | WP-04, WP-02               | done          |
| [WP-35](WP-35-transaction-write-model.md)     | Transaction write model: capture, edit, delete         | `me`     | 6     | WP-05, WP-20, WP-21        | done          |
| [WP-36](WP-36-adr-capture-availability.md)    | ADR: Capture availability (online-only vs. offline)    | `me`     | 3     | WP-03, WP-01               | dropped       |
| [WP-37](WP-37-frontend-capture.md)            | Frontend: quick capture & transaction list             | `claude` | 7     | WP-28, WP-35               | done          |
| [WP-38](WP-38-data-export.md)                 | Full data export                                       | `claude` | 7     | WP-27                      | done          |

## After the MVP

| WP                                  | Title                           | Owner | Phase | Depends on          | Status |
| ----------------------------------- | ------------------------------- | ----- | ----- | ------------------- | ------ |
| [WP-39](WP-39-standing-orders.md)   | Standing orders & recurring items | `claude` | 6  | WP-05, WP-21, WP-35 | done   |
| [WP-40](WP-40-frontend-standing-orders.md) | Frontend: standing orders | `claude` | 7 | WP-39, WP-28, WP-37 | done |
| [WP-41](WP-41-account-projection.md) | Account projection | `claude` | 7 | WP-39, WP-40, WP-28 | done |
| [WP-42](WP-42-financing.md) | Financing & installments | `claude` | 7 | WP-39, WP-40, WP-41, WP-21 | done |
| [WP-43](WP-43-balance-history.md) | Monthly account balances | `claude` | 7 | WP-25, WP-28, WP-41 | done |
| [WP-44](WP-44-statistics.md) | Dynamic statistics | `claude` | 7 | WP-25, WP-28, WP-31 | done |
| [WP-45](WP-45-category-restructuring.md) | Category merge, split & move | `claude` | 7 | WP-07, WP-29, WP-35, WP-39, WP-42 | done |
| [WP-46](WP-46-savings-plan.md) | Savings plan & compound interest | `claude` | 7 | WP-21, WP-28, WP-39 | done |
| [WP-47](WP-47-car-costs.md) | Car cost calculator | `claude` | 7 | WP-21, WP-28, WP-42 | done |
| [WP-48](WP-48-wishlist.md) | Wishlist | `claude` | 7 | WP-21, WP-25, WP-28, WP-31, WP-38 | done |
| [WP-49](WP-49-brokerage-holdings.md) | Brokerage holdings & market value | `claude` | 7 | WP-21, WP-28, WP-38, WP-41, WP-43, WP-46 | done |

## Mac mini, Money Manager stays (2026-12)

Plan and decisions: [PLAN-2026-12](PLAN-2026-12-mac-mini-and-monthly-import.md). Order: WP-53 → WP-52 → WP-50 + WP-51 → initial import → WP-54.

| WP                                  | Title                           | Owner | Phase | Depends on          | Status |
| ----------------------------------- | ------------------------------- | ----- | ----- | ------------------- | ------ |
| [WP-50](WP-50-mac-mini.md) | Run on the Mac mini | `claude` | 7 | — | done |
| [WP-51](WP-51-mac-mini-backups.md) | Simple backups on the Mac mini | `claude` | 7 | WP-50 | done |
| [WP-52](WP-52-recurring-import.md) | Recurring Money Manager import (monthly) | `claude` | 7 | WP-24, WP-30 | done |
| [WP-53](WP-53-capture-toggle.md) | Capture behind a feature toggle | `claude` | 7 | WP-37, WP-39, WP-42 | done |
| [WP-54](WP-54-all-time-figures.md) | All-time figures in overview, matrix and statistics | `claude` | 7 | WP-25, WP-31, WP-44 | done |
| [WP-55](WP-55-annual-costs-recommendation.md) | Bug: transfer recommendation on the wrong account | `claude` | 7 | WP-39, WP-40 | done |
| [WP-56](WP-56-repayment-comparison.md) | Is an early repayment worth it? | `claude` | 7 | WP-42, WP-46 | replaced by WP-57 |
| [WP-57](WP-57-repayment-plans.md) | Repayment plans: scenarios compared by total wealth | `claude` | 7 | WP-42, WP-49 | in progress |
| [WP-58](WP-58-transfers-per-month.md) | What to transfer in each month | `claude` | 7 | WP-55, WP-57 | in progress |
| [WP-59](WP-59-one-repayment-plan.md) | One repayment plan for everything | `claude` | 7 | WP-57, WP-58 | in progress |

## Backlog after the MVP (to be broken into packages later)

| Area                                    | Requirements     | Notes                                                          |
| --------------------------------------- | ---------------- | -------------------------------------------------------------- |
| Monthly account balances                | FR-OV-4          | → [WP-43](WP-43-balance-history.md) (derived only, no snapshots) |
| Standing orders & recurring items       | FR-OV-1, FR-OV-2 | → [WP-39](WP-39-standing-orders.md), UI [WP-40](WP-40-frontend-standing-orders.md) |
| Account projection                      | FR-PRJ-1         | → [WP-41](WP-41-account-projection.md)                         |
| Dynamic statistics                      | FR-IE-6          | → [WP-44](WP-44-statistics.md)                                 |
| Category split/merge                    | FR-CAT-3         | → [WP-45](WP-45-category-restructuring.md) (incl. move + re-assign) |
| Savings plan & ETFs, compound interest  | FR-ETF-\*        | → [WP-46](WP-46-savings-plan.md) (whole euros, rate from standing orders) |
| Car cost calculator                     | FR-CAR-\*        | → [WP-47](WP-47-car-costs.md) (car list + compare 2–4, standard purchase or own offer) |
| Wishlist                                | FR-WL-\*         | → [WP-48](WP-48-wishlist.md) (open wishes as planned spending of the current month) |
| Financing / installments in projections | FR-PRJ-2         | → [WP-42](WP-42-financing.md)                                  |
| Brokerage holdings & market value       | FR-ACC-4         | → [WP-49](WP-49-brokerage-holdings.md) (value per position on reporting dates, carried forward, ADR-0011) |
| Tags                                    | FR-TX-5          | Only if WP-02 shows I use them                                 |
