import type { BalanceHistory, BalanceHistoryMonth } from "./model";

/** Fictional balance histories for UI tests (the repo is public: no real names or amounts). */

function month(
  year: number,
  m: number,
  values: Omit<BalanceHistoryMonth, "year" | "month" | "to" | "current"> & {
    to?: string;
    current?: boolean;
  },
): BalanceHistoryMonth {
  const mm = String(m).padStart(2, "0");
  const last = new Date(Date.UTC(year, m, 0)).getUTCDate();
  return { year, month: m, to: `${year}-${mm}-${last}`, current: false, ...values };
}

export const ACCOUNT_HISTORY: BalanceHistory = {
  account: { id: 1, name: "Girokonto" },
  scope: "private",
  range: "12m",
  today: "2026-11-18",
  openingDate: "2026-07-31",
  openingBalance: 100000,
  months: [
    month(2026, 8, {
      inflows: 250000,
      outflows: -361235,
      corrections: 0,
      endBalance: -11235,
      change: -111235,
    }),
    month(2026, 9, {
      inflows: 250000,
      outflows: -120000,
      corrections: 0,
      endBalance: 118765,
      change: 130000,
    }),
    month(2026, 10, {
      inflows: 527000,
      outflows: -223010,
      corrections: 0,
      endBalance: 422755,
      change: 303990,
    }),
    month(2026, 11, {
      to: "2026-11-18",
      current: true,
      inflows: 4590,
      outflows: -121395,
      corrections: 0,
      endBalance: 305950,
      change: -116805,
    }),
  ],
  hasCorrections: false,
  accounts: [{ account: { id: 1, name: "Girokonto" }, kind: "checking" }],
  withoutMarketValue: false,
  hasMarketValue: false,
};

export const CORRECTED_HISTORY: BalanceHistory = {
  ...ACCOUNT_HISTORY,
  months: ACCOUNT_HISTORY.months.map((m) =>
    m.month === 9
      ? { ...m, corrections: -2340, endBalance: 116425, change: 127660 }
      : m.month === 10
        ? { ...m, endBalance: 420415 }
        : m,
  ),
  hasCorrections: true,
};

export const TOTAL_HISTORY: BalanceHistory = {
  group: "total",
  scope: "private",
  range: "12m",
  today: "2026-11-18",
  openingDate: "2026-09-30",
  openingBalance: 2000000,
  openingLiquid: 1200000,
  openingBrokerage: 800000,
  months: [
    month(2026, 10, {
      inflows: 300000,
      outflows: -200000,
      corrections: 0,
      endBalance: 2100000,
      change: 100000,
      liquid: 1250000,
      brokerage: 850000,
    }),
    month(2026, 11, {
      to: "2026-11-18",
      current: true,
      inflows: 0,
      outflows: -50000,
      corrections: 0,
      endBalance: 2050000,
      change: -50000,
      liquid: 1200000,
      brokerage: 850000,
    }),
  ],
  hasCorrections: false,
  accounts: [
    { account: { id: 1, name: "Girokonto" }, kind: "checking" },
    { account: { id: 5, name: "Depot" }, kind: "brokerage" },
    { account: { id: 4, name: "Altkonto" }, kind: "checking", closedOn: "2024-01-31" },
  ],
  withoutMarketValue: true,
  hasMarketValue: false,
};

export const EMPTY_HISTORY: BalanceHistory = {
  account: { id: 3, name: "Bargeld" },
  scope: "private",
  range: "12m",
  today: "2026-11-18",
  months: [],
  hasCorrections: false,
  accounts: [{ account: { id: 3, name: "Bargeld" }, kind: "cash" }],
  withoutMarketValue: false,
  hasMarketValue: false,
};
