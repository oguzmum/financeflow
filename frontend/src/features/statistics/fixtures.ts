import type { MainShare, SavingsRateYear, TrendStatistics, YearStatistics } from "./model";

// Fictional figures (the repo is public)

const values = (current: number, previous: number, changePercent?: number) => ({
  current,
  previous,
  change: current - previous,
  ...(changePercent === undefined ? {} : { changePercent }),
});

const share = (
  id: number,
  name: string,
  amount: number,
  percent: number,
  costType?: "fixed" | "variable",
): MainShare => ({ id, name, amount, percent, ...(costType ? { costType } : {}) });

/** Expenses 2026 (running, up to 18.11.) against 2025, private. */
export const EXPENSE_STATS: YearStatistics = {
  year: 2026,
  kind: "expense",
  scope: "private",
  current: true,
  cutoff: "2026-11-18",
  hasPrevious: true,
  keyFigures: {
    months: 10,
    previousMonths: 12,
    income: {
      sum: 3_425_000,
      previousSum: 3_640_000,
      average: 328_500,
      previousAverage: 303_333,
      averageChange: 25_167,
    },
    expense: {
      sum: 2_630_650,
      previousSum: 2_946_960,
      average: 245_767,
      previousAverage: 245_580,
      averageChange: 187,
    },
    fixed: {
      sum: 1_180_470,
      previousSum: 1_257_900,
      average: 110_000,
      previousAverage: 104_825,
      averageChange: 5_175,
    },
    variable: {
      sum: 1_450_180,
      previousSum: 1_689_060,
      average: 135_767,
      previousAverage: 140_755,
      averageChange: -4_988,
    },
    savingsRate: 23.2,
    previousSavingsRate: 19,
    savingsRateChange: 4.2,
  },
  comparison: {
    mains: [
      {
        id: 50,
        name: "Freizeit",
        archived: false,
        costType: "variable",
        values: values(264_015, 391_270, -32.5),
        rows: [
          {
            categoryId: 51,
            name: "Restaurants",
            archived: false,
            values: values(112_040, 185_030, -39.4),
          },
          { categoryId: 50, archived: false, values: values(151_975, 206_240, -26.3) },
        ],
      },
      {
        id: 20,
        name: "Wohnen",
        archived: false,
        costType: "fixed",
        values: values(935_000, 1_020_000, -8.3),
        rows: [{ categoryId: 20, archived: false, values: values(935_000, 1_020_000, -8.3) }],
      },
      {
        id: 60,
        name: "Bildung",
        archived: false,
        costType: "variable",
        values: values(24_000, 0),
        rows: [{ categoryId: 60, archived: false, values: values(24_000, 0) }],
      },
    ],
    costTypes: [
      { costType: "fixed", values: values(1_180_470, 1_257_900, -6.2) },
      { costType: "variable", values: values(1_450_180, 1_689_060, -14.1) },
    ],
    total: values(2_630_650, 2_946_960, -10.7),
  },
  monthly: {
    current: [
      240_000, 230_000, 250_000, 260_000, 270_000, 250_000, 300_000, 320_000, 240_000, 230_000,
      40_650,
    ],
    previous: [
      240_000, 230_000, 250_000, 250_000, 260_000, 250_000, 310_000, 330_000, 250_000, 240_000,
      250_000, 336_960,
    ],
  },
  shares: {
    total: 2_630_650,
    mains: [
      share(20, "Wohnen", 935_000, 35.5, "fixed"),
      share(10, "Lebensmittel", 397_998, 15.1, "variable"),
      share(50, "Freizeit", 264_015, 10, "variable"),
      share(70, "Abos", 61_240, 2.3, "fixed"),
      share(80, "Gesundheit", 49_812, 1.9, "variable"),
      share(60, "Bildung", 24_000, 0.9, "variable"),
    ],
    costTypes: [
      { costType: "fixed", amount: 1_180_470, percent: 44.9 },
      { costType: "variable", amount: 1_450_180, percent: 55.1 },
    ],
  },
};

/** The same year without a previous year (the scope's first year). */
export const FIRST_YEAR_STATS: YearStatistics = {
  ...EXPENSE_STATS,
  current: false,
  cutoff: "2025-12-31",
  year: 2025,
  hasPrevious: false,
};

export const TREND: TrendStatistics = {
  kind: "expense",
  scope: "private",
  range: "5y",
  cutoff: "2026-11-18",
  months: [
    { year: 2025, month: 11, sum: 30_000, current: false },
    { year: 2025, month: 12, sum: 45_000, movingAverage: 36_000, current: false },
    { year: 2026, month: 1, sum: 28_302, movingAverage: 35_500, current: false },
    { year: 2026, month: 11, sum: 12_000, current: true },
  ],
  summary: {
    fullMonths: 3,
    average: 34_434,
    highest: { year: 2025, month: 12, sum: 45_000, movingAverage: 36_000, current: false },
    lowest: { year: 2026, month: 1, sum: 28_302, movingAverage: 35_500, current: false },
  },
  years: [
    { year: 2026, sum: 40_302, current: true },
    { year: 2025, sum: 75_000, current: false },
  ],
};

export const SAVINGS_RATES: SavingsRateYear[] = [
  { year: 2026, income: 3_425_000, expense: 2_630_650, result: 794_350, rate: 23.2, current: true },
  { year: 2025, income: 3_640_000, expense: 2_946_960, result: 693_040, rate: 19, current: false },
  { year: 2024, income: 0, expense: 1_000, result: -1_000, current: false },
];
