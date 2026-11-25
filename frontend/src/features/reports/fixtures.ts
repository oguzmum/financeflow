import type { Amounts, YearReport } from "./model";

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
