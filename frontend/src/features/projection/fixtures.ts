import type { Projection, ProjectionMonth } from "./model";

/** Fictional projections for UI tests (the repo is public: no real names or amounts). */

function month(
  year: number,
  m: number,
  values: Omit<ProjectionMonth, "year" | "month" | "from" | "to"> & { from?: string },
): ProjectionMonth {
  const mm = String(m).padStart(2, "0");
  const last = new Date(Date.UTC(year, m, 0)).getUTCDate();
  return { year, month: m, from: `${year}-${mm}-01`, to: `${year}-${mm}-${last}`, ...values };
}

export const ACCOUNT_PROJECTION: Projection = {
  account: { id: 1, name: "Girokonto" },
  horizon: 6,
  startDate: "2026-11-18",
  startBalance: 120000,
  endDate: "2027-04-30",
  endBalance: 95000,
  lowest: { balance: -4000, date: "2027-03-26" },
  months: [
    month(2026, 11, {
      from: "2026-11-19",
      inflows: 0,
      outflows: -30000,
      endBalance: 90000,
      lowestBalance: 90000,
      lowestDate: "2026-11-30",
    }),
    month(2026, 12, {
      inflows: 250000,
      outflows: -230000,
      endBalance: 110000,
      lowestBalance: 20000,
      lowestDate: "2026-12-26",
    }),
    month(2027, 1, {
      inflows: 250000,
      outflows: -240000,
      endBalance: 120000,
      lowestBalance: 15000,
      lowestDate: "2027-01-26",
    }),
    month(2027, 2, {
      inflows: 250000,
      outflows: -245000,
      endBalance: 125000,
      lowestBalance: 12000,
      lowestDate: "2027-02-26",
    }),
    month(2027, 3, {
      inflows: 250000,
      outflows: -400000,
      endBalance: -25000,
      lowestBalance: -4000,
      lowestDate: "2027-03-26",
    }),
    month(2027, 4, {
      inflows: 250000,
      outflows: -130000,
      endBalance: 95000,
      lowestBalance: 1000,
      lowestDate: "2027-04-26",
    }),
  ],
  variable: {
    included: true,
    monthly: -81240,
    months: 6,
    basisFrom: "2026-05-01",
    basisTo: "2026-10-31",
    accounts: [{ account: { id: 1, name: "Girokonto" }, monthly: -81240, months: 6 }],
  },
  warnings: [
    {
      standingOrderId: 7,
      name: "Streaming",
      dueDate: "2026-11-15",
      amount: 1299,
      message: "Die Kategorie „Zeitschrift“ ist archiviert.",
    },
  ],
  standingOrders: 3,
  futureBookings: 1,
  accounts: [
    {
      account: { id: 1, name: "Girokonto" },
      kind: "checking",
      startBalance: 120000,
      endBalance: 95000,
    },
  ],
  onlyBrokerage: false,
};

/** An account without standing orders and future bookings: a flat line. */
export const FLAT_PROJECTION: Projection = {
  account: { id: 3, name: "Bargeld" },
  horizon: 6,
  startDate: "2026-11-18",
  startBalance: 5000,
  endDate: "2027-04-30",
  endBalance: 5000,
  lowest: { balance: 5000, date: "2026-11-19" },
  months: [11, 12, 1, 2, 3, 4].map((m) =>
    month(m > 10 ? 2026 : 2027, m, {
      inflows: 0,
      outflows: 0,
      endBalance: 5000,
      lowestBalance: 5000,
      lowestDate:
        m === 11 ? "2026-11-19" : `${m > 10 ? 2026 : 2027}-${String(m).padStart(2, "0")}-01`,
    }),
  ),
  variable: { included: true, monthly: 0, months: 0, accounts: [] },
  warnings: [],
  standingOrders: 0,
  futureBookings: 0,
  accounts: [
    { account: { id: 3, name: "Bargeld" }, kind: "cash", startBalance: 5000, endBalance: 5000 },
  ],
  onlyBrokerage: false,
};

export const TOTAL_PROJECTION: Projection = {
  group: "total",
  scope: "private",
  horizon: 6,
  startDate: "2026-11-18",
  startBalance: 1000000,
  endDate: "2027-04-30",
  endBalance: 1100000,
  lowest: { balance: 990000, date: "2026-11-26" },
  months: [11, 12, 1, 2, 3, 4].map((m, index) =>
    month(m > 10 ? 2026 : 2027, m, {
      inflows: 250000,
      outflows: -230000,
      endBalance: 1000000 + 20000 * (index + 1) - (index === 5 ? 20000 : 0),
      lowestBalance: 990000 + 20000 * index,
      lowestDate: `${m > 10 ? 2026 : 2027}-${String(m).padStart(2, "0")}-26`,
      liquid: 600000 - 10000 * index,
      brokerage: 400000 + 30000 * (index + 1),
    }),
  ),
  variable: {
    included: true,
    monthly: -95240,
    months: 6,
    basisFrom: "2026-05-01",
    basisTo: "2026-10-31",
    accounts: [
      { account: { id: 1, name: "Girokonto" }, monthly: -81240, months: 6 },
      { account: { id: 2, name: "Tagesgeld" }, monthly: -14000, months: 6 },
    ],
  },
  warnings: [],
  standingOrders: 4,
  futureBookings: 0,
  accounts: [
    {
      account: { id: 1, name: "Girokonto" },
      kind: "checking",
      startBalance: 120000,
      endBalance: 150000,
    },
    {
      account: { id: 2, name: "Tagesgeld" },
      kind: "savings",
      parentId: 1,
      startBalance: 500000,
      endBalance: 400000,
    },
    {
      account: { id: 5, name: "Depot" },
      kind: "brokerage",
      startBalance: 380000,
      endBalance: 550000,
    },
  ],
  onlyBrokerage: false,
};
