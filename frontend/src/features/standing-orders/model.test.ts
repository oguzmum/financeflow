import { describe, expect, it } from "vitest";
import type { StandingOrderOverview, StandingOrderSummary } from "../../api/types";
import {
  dueDate,
  emptyOrderForm,
  firstDueOnOrAfter,
  formatShare,
  groupOrders,
  bucketOf,
  monthDue,
  monthlyAmount,
  orderTotals,
  occurrenceAction,
  paidFromLabel,
  parseMonthParam,
  parseSort,
  pastAnchorHint,
  scheduleText,
  serverOrderErrors,
  sortOrders,
  stepMonth,
  summary,
  validateAmountChange,
  validateOrderForm,
  versionTags,
} from "./model";

const section = (total: number) => ({ items: [], total });

describe("months", () => {
  it("steps across year ends", () => {
    expect(stepMonth({ year: 2026, month: 12 }, 1)).toEqual({ year: 2027, month: 1 });
    expect(stepMonth({ year: 2026, month: 1 }, -1)).toEqual({ year: 2025, month: 12 });
  });

  it("parses only valid month params", () => {
    expect(parseMonthParam("2026-11")).toEqual({ year: 2026, month: 11 });
    expect(parseMonthParam("2026-13")).toBeUndefined();
    expect(parseMonthParam(null)).toBeUndefined();
  });
});

describe("due dates", () => {
  it("are computed from the anchor and clamp to the month end", () => {
    expect(dueDate("2026-01-31", "monthly", 1)).toBe("2026-02-28");
    expect(dueDate("2026-01-31", "monthly", 2)).toBe("2026-03-31");
    expect(dueDate("2027-11-30", "quarterly", 1)).toBe("2028-02-29");
  });

  it("finds the first one on or after a date, within the end date", () => {
    expect(firstDueOnOrAfter("2026-01-15", "quarterly", "2026-11-25")).toBe("2027-01-15");
    expect(firstDueOnOrAfter("2020-03-01", "yearly", "2026-03-01")).toBe("2026-03-01");
    expect(firstDueOnOrAfter("2026-01-15", "monthly", "2026-11-25", "2026-11-30")).toBeUndefined();
  });

  it("finds the first one when the date's month is earlier in the year than the anchor's", () => {
    expect(firstDueOnOrAfter("2025-12-15", "monthly", "2026-01-01")).toBe("2026-01-15");
    expect(firstDueOnOrAfter("2025-11-10", "yearly", "2026-02-01")).toBe("2026-11-10");
  });
});

describe("due in a month", () => {
  const order = { interval: "quarterly", anchorDate: "2026-01-15" } as const;
  const december = { year: 2026, month: 12 };

  it("gives the due date in the month, else the next one", () => {
    expect(monthDue({ ...order, anchorDate: "2025-12-15" }, december)).toEqual({
      due: "2026-12-15",
    });
    expect(monthDue(order, december)).toEqual({ next: "2027-01-15" });
    expect(monthDue({ interval: "monthly", anchorDate: "2026-01-31" }, december)).toEqual({
      due: "2026-12-31",
    });
  });

  it("knows nothing is due after the end date or before the start", () => {
    expect(monthDue({ ...order, endDate: "2026-12-31" }, december)).toEqual({});
    expect(monthDue({ interval: "monthly", anchorDate: "2027-03-01" }, december)).toEqual({
      next: "2027-03-01",
    });
  });
});

describe("labels", () => {
  it("describes the schedule", () => {
    expect(scheduleText("monthly", "2026-01-01")).toBe("monatlich am 01.");
    expect(scheduleText("yearly", "2023-11-01")).toBe("jährlich am 01.11.");
  });

  it("names paid-from items by month for yearly ones", () => {
    expect(paidFromLabel({ name: "ADAC", interval: "yearly", nextDueDate: "2027-01-10" })).toBe(
      "Jan · ADAC",
    );
    expect(paidFromLabel({ name: "Rundfunk", interval: "quarterly" })).toBe(
      "vierteljährl. · Rundfunk",
    );
  });

  it("offers skip, undo or nothing", () => {
    expect(occurrenceAction("booked")).toBe("skip");
    expect(occurrenceAction("skipped")).toBe("undo");
    expect(occurrenceAction("not_booked")).toBeUndefined();
  });
});

describe("summary", () => {
  it("takes the server's sums and computes shares of the net income", () => {
    const overview = {
      income: section(285000),
      costs: section(135478),
      transfers: section(74500),
      left: 75022,
    } as unknown as StandingOrderOverview;
    const result = summary(overview);
    expect(result.left).toBe(75022);
    expect(result.shares).toEqual({ costs: 47.5, transfers: 26.1, left: 26.3 });
    expect(formatShare(47.5)).toBe("47,5 %");
  });

  it("has no shares without income", () => {
    const overview = {
      income: section(0),
      costs: section(1000),
      transfers: section(0),
      left: -1000,
    } as unknown as StandingOrderOverview;
    expect(summary(overview).shares).toBeUndefined();
  });
});

describe("amount versions", () => {
  it("tags the one valid today and later ones", () => {
    const amounts = [
      { validFrom: "2025-01-01", amount: 1 },
      { validFrom: "2026-01-01", amount: 2 },
      { validFrom: "2027-01-01", amount: 3 },
    ];
    expect(versionTags(amounts, "2026-11-25")).toEqual([undefined, "aktuell", "geplant"]);
    // Before the start: the first one is current
    expect(versionTags(amounts, "2024-06-01")).toEqual(["aktuell", "geplant", "geplant"]);
  });

  it("checks an amount change", () => {
    expect(validateAmountChange("2027-01-01", "860", "2026-01-01").input).toEqual({
      validFrom: "2027-01-01",
      amount: 86000,
    });
    expect(validateAmountChange("2025-12-01", "0", "2026-01-01").errors).toEqual({
      validFrom: "Frühestens ab der ersten Ausführung (01.01.2026).",
      amount: "Betrag ungültig, größer als 0, z. B. 42,90.",
    });
  });
});

describe("create form", () => {
  const base = { ...emptyOrderForm("2026-11-25", "1"), name: " Miete ", amount: "820" };

  it("builds the API body", () => {
    expect(validateOrderForm({ ...base, categoryId: "20", note: " Wohnung " }).input).toEqual({
      name: "Miete",
      kind: "expense",
      accountId: 1,
      categoryId: 20,
      interval: "monthly",
      anchorDate: "2026-11-25",
      amount: 82000,
      note: "Wohnung",
    });
  });

  it("mirrors the contract's checks", () => {
    const errors = validateOrderForm({
      ...base,
      kind: "transfer",
      name: "x".repeat(61),
      toAccountId: "1",
      amount: "0",
      endDate: "2026-11-01",
    }).errors;
    expect(errors).toEqual({
      name: "Höchstens 60 Zeichen.",
      amount: "Betrag ungültig, größer als 0, z. B. 42,90.",
      toAccountId: "Zielkonto muss ein anderes Konto sein.",
      endDate: "Die letzte Ausführung liegt vor der ersten.",
    });
  });

  it("hints that executions before today aren't booked", () => {
    expect(pastAnchorHint(base, "2026-11-25")).toBeUndefined();
    expect(
      pastAnchorHint({ ...base, anchorDate: "2026-01-15", interval: "quarterly" }, "2026-11-25"),
    ).toBe(
      "Ausführungen vor heute werden nicht gebucht. Die nächste am 15.01.2027 wird automatisch gebucht.",
    );
  });

  it("puts server messages on their field", () => {
    expect(serverOrderErrors(undefined, "", { name: "zu lang" }, "expense")).toEqual({
      name: "zu lang",
    });
    expect(serverOrderErrors("CATEGORY_ARCHIVED", "Archiviert.", {}, "expense")).toEqual({
      categoryId: "Archiviert.",
    });
    expect(
      serverOrderErrors(
        "STANDING_ORDER_INVALID",
        "Die letzte Ausführung liegt vor …",
        {},
        "income",
      ),
    ).toEqual({ endDate: "Die letzte Ausführung liegt vor …" });
    expect(serverOrderErrors("INTERNAL", "Fehler", {}, "income")).toEqual({});
  });
});

describe("groups and sorting of all orders", () => {
  const row = (
    name: string,
    currentAmount: number,
    partial: Partial<StandingOrderSummary> = {},
  ): StandingOrderSummary => ({
    id: 1,
    name,
    kind: "expense",
    account: { id: 1, name: "Girokonto" },
    interval: "monthly",
    anchorDate: "2026-01-01",
    ended: false,
    currentAmount,
    ...partial,
  });
  const names = (rows: readonly { name: string }[]) => rows.map(({ name }) => name);

  it("groups by kind, keeps the order within and leaves out empty kinds", () => {
    const groups = groupOrders([
      row("Gehalt", 1, { kind: "income" }),
      row("Strom", 1),
      row("Miete", 1),
    ]);
    expect(groups.map(({ title, rows }) => [title, names(rows)])).toEqual([
      ["Ausgaben", ["Strom", "Miete"]],
      ["Einnahmen", ["Gehalt"]],
    ]);
  });

  it("sorts by name the German way and by the monthly share, ties by name", () => {
    const rows = [
      row("Zeitung", 2000),
      row("Öl", 12000, { interval: "yearly" }),
      row("apotheke", 2000),
      row("Strom", 9000),
    ];
    expect(names(sortOrders(rows, "name"))).toEqual(["apotheke", "Öl", "Strom", "Zeitung"]);
    expect(names(sortOrders(rows, "name-ab"))).toEqual(["Zeitung", "Strom", "Öl", "apotheke"]);
    // 120,00 a year is 10,00 a month
    expect(names(sortOrders(rows, "betrag-ab"))).toEqual(["Strom", "apotheke", "Zeitung", "Öl"]);
    expect(names(sortOrders(rows, "betrag"))).toEqual(["Öl", "apotheke", "Zeitung", "Strom"]);
  });

  it("falls back to the name for an unknown sort order", () => {
    expect(parseSort("betrag-ab")).toBe("betrag-ab");
    expect(parseSort("quatsch")).toBe("name");
    expect(parseSort(null)).toBe("name");
  });
});

describe("totals of all orders", () => {
  const order = (
    partial: Partial<StandingOrderSummary> & Pick<StandingOrderSummary, "kind" | "currentAmount">,
  ): StandingOrderSummary => ({
    id: 1,
    name: "x",
    account: { id: 1, name: "Girokonto" },
    interval: "monthly",
    anchorDate: "2026-01-01",
    ended: false,
    ...partial,
  });

  // Girokonto (checking), Tagesgeld (savings), Bargeld (cash), Depot (brokerage), Jährliche Kosten (savings, the
  // annual-costs reserve)
  const accounts = [
    { id: 1, kind: "checking", annualCostsReserve: false },
    { id: 2, kind: "savings", annualCostsReserve: false },
    { id: 3, kind: "cash", annualCostsReserve: false },
    { id: 4, kind: "brokerage", annualCostsReserve: false },
    { id: 5, kind: "savings", annualCostsReserve: true },
  ] as const;
  const transfer = (to: number, amount: number, partial: Partial<StandingOrderSummary> = {}) =>
    order({
      kind: "transfer",
      currentAmount: amount,
      toAccount: { id: to, name: `#${to}` },
      ...partial,
    });

  it("adds up running income and expenses per year and as a monthly average", () => {
    const totals = orderTotals(
      [
        order({ kind: "income", currentAmount: 285000 }),
        order({ kind: "expense", currentAmount: 82000 }),
        order({ kind: "expense", currentAmount: 5400, interval: "yearly" }),
        order({ kind: "expense", currentAmount: 5508, interval: "quarterly" }),
        order({ kind: "expense", currentAmount: 2490, ended: true }),
      ],
      accounts,
    );
    expect(totals.income).toEqual({ yearly: 3420000, monthly: 285000 });
    // 984000 + 5400 + 22032 = 1011432 per year
    expect(totals.expenses).toEqual({ yearly: 1011432, monthly: 84286 });
    expect(totals.left).toEqual({ yearly: 2408568, monthly: 200714 });
  });

  it("takes transfers to savings and brokerage off what's left, but not those to spending accounts", () => {
    const totals = orderTotals(
      [
        order({ kind: "income", currentAmount: 285000 }),
        transfer(2, 50000),
        transfer(4, 30000, { interval: "quarterly" }),
        // to cash: still money to spend
        transfer(3, 15000),
        // savings to brokerage: the money had left the spending accounts already
        transfer(4, 10000, { account: { id: 2, name: "Tagesgeld" } }),
        transfer(2, 99999, { ended: true }),
        // to the annual-costs reserve: the yearly costs it pays are in the expenses already
        transfer(5, 4600),
      ],
      accounts,
    );
    expect(totals.transfers).toEqual({ yearly: 720000, monthly: 60000 });
    expect(totals.spending).toEqual({ yearly: 180000, monthly: 15000 });
    expect(totals.left).toEqual({ yearly: 2700000, monthly: 225000 });
  });

  it("names the bucket each order counts in", () => {
    expect(bucketOf(order({ kind: "income", currentAmount: 1 }), accounts)).toBe("income");
    expect(bucketOf(order({ kind: "expense", currentAmount: 1 }), accounts)).toBe("expenses");
    expect(bucketOf(transfer(2, 1), accounts)).toBe("transfers");
    expect(bucketOf(transfer(4, 1), accounts)).toBe("transfers");
    expect(bucketOf(transfer(3, 1), accounts)).toBe("spending");
    expect(bucketOf(transfer(5, 1), accounts)).toBe("reserve");
    expect(bucketOf(transfer(4, 1, { account: { id: 2, name: "Tagesgeld" } }), accounts)).toBe(
      "fromSavings",
    );
    expect(bucketOf(order({ kind: "expense", currentAmount: 1, ended: true }), accounts)).toBe(
      undefined,
    );
  });

  it("adds up the rounded monthly share of each order, so the rows sum to the total", () => {
    expect(
      monthlyAmount(order({ kind: "expense", currentAmount: 5508, interval: "quarterly" })),
    ).toBe(1836);
    expect(monthlyAmount(order({ kind: "expense", currentAmount: 1000, interval: "yearly" }))).toBe(
      83,
    );
    const yearlyThousand = order({ kind: "expense", currentAmount: 1000, interval: "yearly" });
    const totals = orderTotals([yearlyThousand, yearlyThousand, yearlyThousand], accounts);
    expect(totals.expenses).toEqual({ yearly: 3000, monthly: 249 });
    expect(totals.left).toEqual({ yearly: -3000, monthly: -249 });
  });
});
