# WP-18: MVP screen designs

|                |                                                                           |
| -------------- | ------------------------------------------------------------------------- |
| **Owner**      | `claude`                                                                  |
| **Phase**      | 5 · UI design                                                             |
| **Status**     | done                                                                      |
| **Depends on** | [WP-17](WP-17-design-system.md), [WP-16](WP-16-import-pipeline-design.md) |

## Goal

Design the MVP screens on top of the design system.

## Definition of done

- [x] Design artifact with: **quick capture (mobile-first)**, transaction list, overview (MVP version: income/expenses per month), expenses matrix (fixed/variable, main/sub, totals), income view, transaction drill-down, import wizard (upload → mapping → preview → result), category & account management
- [x] Mobile variants for quick capture, overview and expenses
- [x] Reviewed by you; the import wizard matches the flow from WP-16
- [x] Reviewed by Claude

## Log

- 2026-11-15: First version published: [FinanceFlow MVP-Screens](https://claude.ai/artifact/395mvQjtFjT7dLoQBYxR8r) (private, owner only). Design canvas on top of the WP-17 design system (tokens and `ff-` components copied in), 15 artboards in five rows, each with a light/dark toggle. All sample data fictional; the numbers agree across screens (matrix = overview = drill-down).
  - **Overview** (desktop, mobile): MVP version from the year reports only: income, expenses and result per month for the chosen year and scope, chart and month table, fixed/variable split, account balances from `/accounts`.
  - **Capture** (mobile): bottom sheet with kind switch, hero amount, most-used category chips, account, date, note. Second state: transfer with a missing target account (field error + message, FR-TX-1).
  - **Bookings** (desktop): search, period, account and category filters, day groups, cursor paging ("Weitere laden"), edit panel with delete (FR-TX-3/4). Corrections are only created from the account screen.
  - **Expenses / income** (desktop): year matrix 12 months + year, expenses grouped fixed → variable → main → sub with collapsible mains and "(ohne Unterkategorie)" rows, matching `YearReport`. **Drill-down**: side panel over the matrix listing exactly the bookings of the cell, with their sum. **Expenses mobile**: one month at a time, main categories with fixed/variable meter, tap to drill down.
  - **Import wizard**: Dateien → Zuordnung → Vorschau → Ergebnis, following WP-16/ADR-0008: no mapping UI, step 2 shows the blocked batch with paste-ready YAML snippets (`unmappedYaml`) and the other problems with their raw source line; step 3 shows the count check from `ImportPreview` and the account balances incl. closed accounts; step 4 shows the result and the failed state (retry/discard).
  - **Accounts**: cards per scope with sub-accounts, closed accounts listed separately, balance correction panel with the resulting correction amount. **Categories**: expense/income tree with cost type, archived entries, edit panel showing the delete and `/` rules.
  - Open for review: (1) overview content for the MVP (the month table duplicates the chart, maybe one is enough); (2) mobile navigation: "Mehr" tab for accounts, categories and migration; (3) migration problem messages are still English in the backend; the wizard needs them in German (WP-30); (4) no mobile booking list yet, the desktop table stacks to `ff-rows` per the design system.
- 2026-11-15: Reviewed: accepted as published, the open points stay as they are.
