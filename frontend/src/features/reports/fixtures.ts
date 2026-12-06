import type { Amounts, YearReport } from "./model";
import type { PeriodReport, PeriodStatistics, YearAmounts } from "./period";

/** Month values (January first, missing months 0) with their year sum. */
export function amounts(...months: number[]): Amounts {
  const full = Array.from({ length: 12 }, (_, i) => months[i] ?? 0);
  return { months: full, year: full.reduce((sum, value) => sum + value, 0) };
}

function add(...rows: Amounts[]): Amounts {
  return amounts(
    ...Array.from({ length: 12 }, (_, i) => rows.reduce((sum, row) => sum + row.months[i]!, 0)),
  );
}

// Fictional figures (the repo is public)
const rent = amounts(80000, 80000, 80000);
const supermarket = amounts(30000, 25000, 0);
const bakery = amounts(2000, 0, 1500);
const groceriesOther = amounts(0, 1000, 0);
const groceries = add(supermarket, bakery, groceriesOther);

/** Expenses 2026, private: Wohnen (fixed, no subcategories), Lebensmittel (variable) with two subs and a direct row. */
export const EXPENSES: YearReport = {
  year: 2026,
  kind: "expense",
  scope: "private",
  groups: [
    {
      costType: "fixed",
      mains: [
        {
          id: 20,
          name: "Wohnen",
          archived: false,
          rows: [{ categoryId: 20, archived: false, amounts: rent }],
          subtotal: rent,
        },
      ],
      subtotal: rent,
    },
    {
      costType: "variable",
      mains: [
        {
          id: 10,
          name: "Lebensmittel",
          archived: false,
          rows: [
            { categoryId: 11, name: "Supermarkt", archived: false, amounts: supermarket },
            { categoryId: 12, name: "Bäckerei", archived: true, amounts: bakery },
            { categoryId: 10, archived: false, amounts: groceriesOther },
          ],
          subtotal: groceries,
        },
      ],
      subtotal: groceries,
    },
  ],
  total: add(rent, groceries),
};

const salary = amounts(250000, 250000, 250000);
const gifts = amounts(0, 5000, 0);

export const INCOME: YearReport = {
  year: 2026,
  kind: "income",
  scope: "private",
  groups: [
    {
      mains: [
        {
          id: 40,
          name: "Gehalt",
          archived: false,
          rows: [{ categoryId: 40, archived: false, amounts: salary }],
          subtotal: salary,
        },
        {
          id: 41,
          name: "Geschenke",
          archived: false,
          rows: [{ categoryId: 41, archived: false, amounts: gifts }],
          subtotal: gifts,
        },
      ],
      subtotal: add(salary, gifts),
    },
  ],
  total: add(salary, gifts),
};

/** The empty layout the API returns for a year without data. */
export function emptyReport(
  kind: YearReport["kind"],
  year: number,
  scope: YearReport["scope"],
): YearReport {
  return { year, kind, scope, groups: [], total: amounts() };
}

/**
 * WP-48: `EXPENSES` with the planned wishlist line (420,00 € in March under Lebensmittel › Supermarkt): one extra row
 * flagged `planned` as the last row of Lebensmittel, counted into its main, the variable group and the total.
 */
export function withPlanned(month = 3): YearReport {
  const plannedAmounts = amounts(
    ...Array.from({ length: 12 }, (_, i) => (i + 1 === month ? 42000 : 0)),
  );
  const plannedGroceries = add(groceries, plannedAmounts);
  return {
    ...EXPENSES,
    groups: [
      EXPENSES.groups[0]!,
      {
        costType: "variable",
        mains: [
          {
            ...EXPENSES.groups[1]!.mains[0]!,
            rows: [
              ...EXPENSES.groups[1]!.mains[0]!.rows,
              {
                categoryId: 11,
                name: "Wunschliste (geplant)",
                archived: false,
                amounts: plannedAmounts,
                planned: true,
              },
            ],
            subtotal: plannedGroceries,
          },
        ],
        subtotal: plannedGroceries,
      },
    ],
    total: add(rent, plannedGroceries),
    planned: {
      categoryId: 11,
      mainCategoryId: 10,
      costType: "variable",
      month,
      amount: 42000,
      items: [
        { id: 1, name: "Fahrradhelm", countedPrice: 12000 },
        { id: 2, name: "Kaffeemühle", countedPrice: 30000 },
      ],
    },
  };
}

// --- periods (WP-54) --------------------------------------------------------------------------------------------------

/** Year values (oldest first) with their sum. */
export function yearAmounts(...years: number[]): YearAmounts {
  return { years, sum: years.reduce((sum, value) => sum + value, 0) };
}

/** Expenses 2025–2026, private: Wohnen (fixed) and Lebensmittel (variable) with Supermarkt and a direct row. */
export const PERIOD_EXPENSES: PeriodReport = {
  from: 2025,
  to: 2026,
  kind: "expense",
  scope: "private",
  cutoff: "2026-11-18",
  years: [2025, 2026],
  groups: [
    {
      costType: "fixed",
      mains: [
        {
          id: 20,
          name: "Wohnen",
          archived: false,
          rows: [{ categoryId: 20, archived: false, amounts: yearAmounts(900000, 960000) }],
          subtotal: yearAmounts(900000, 960000),
        },
      ],
      subtotal: yearAmounts(900000, 960000),
    },
    {
      costType: "variable",
      mains: [
        {
          id: 30,
          name: "Lebensmittel",
          archived: false,
          rows: [
            { categoryId: 30, archived: false, amounts: yearAmounts(1000, 0) },
            {
              categoryId: 31,
              name: "Supermarkt",
              archived: false,
              amounts: yearAmounts(300000, 280000),
            },
          ],
          subtotal: yearAmounts(301000, 280000),
        },
      ],
      subtotal: yearAmounts(301000, 280000),
    },
  ],
  total: yearAmounts(1201000, 1240000),
};

export const PERIOD_STATISTICS: PeriodStatistics = {
  from: 2025,
  to: 2026,
  scope: "private",
  cutoff: "2026-11-18",
  current: true,
  months: 22,
  income: { sum: 6000000, average: 260000, yearAverage: 3120000 },
  expense: { sum: 2441000, average: 105000, yearAverage: 1260000 },
  fixed: { sum: 1860000, average: 80000, yearAverage: 960000 },
  variable: { sum: 581000, average: 25000, yearAverage: 300000 },
  savingsRate: 59.3,
  years: [
    { year: 2025, income: 3000000, expense: 1201000, result: 1799000, rate: 60, current: false },
    { year: 2026, income: 3000000, expense: 1240000, result: 1760000, rate: 58.7, current: true },
  ],
  expenseShares: {
    total: 2441000,
    mains: [
      { id: 20, name: "Wohnen", costType: "fixed", amount: 1860000, percent: 76.2 },
      { id: 30, name: "Lebensmittel", costType: "variable", amount: 581000, percent: 23.8 },
    ],
    costTypes: [
      { costType: "fixed", amount: 1860000, percent: 76.2 },
      { costType: "variable", amount: 581000, percent: 23.8 },
    ],
  },
  incomeShares: { total: 6000000, mains: [], costTypes: [] },
};
