import { describe, expect, it } from "vitest";
import { EXPENSES, INCOME, amounts, withPlanned } from "./fixtures";
import {
  axisTicks,
  biggestMain,
  cellKey,
  cellQuery,
  costTypeSplit,
  foldableMains,
  formatAxis,
  formatMatrix,
  includesPlanned,
  initialMonth,
  matrixLines,
  monthResults,
  parseScope,
  parseYear,
  percent,
  periodMains,
  pickYear,
  yearOptions,
} from "./model";

describe("year and scope", () => {
  it("picks the requested year, else the current one, else the newest with data", () => {
    expect(pickYear([2026, 2025, 2024], 2025, 2026)).toBe(2025);
    expect(pickYear([2026, 2025, 2024], 2019, 2026)).toBe(2026);
    expect(pickYear([2025, 2024], undefined, 2026)).toBe(2025);
    expect(pickYear([], 2025, 2026)).toBe(2026);
    // The current year can be picked before it has data
    expect(pickYear([2025, 2024], 2026, 2026)).toBe(2026);
  });

  it("offers every year with data, the current year and the shown one", () => {
    expect(yearOptions([2026, 2024], 2026, 2026)).toEqual([2026, 2024]);
    expect(yearOptions([2024, 2023], 2024, 2026)).toEqual([2026, 2024, 2023]);
    expect(yearOptions([2024], 2022, 2026)).toEqual([2026, 2024, 2022]);
  });

  it("parses the URL values", () => {
    expect(parseScope("geschaeftlich")).toBe("business");
    expect(parseScope("privat")).toBe("private");
    expect(parseScope("business")).toBeUndefined();
    expect(parseYear("2025")).toBe(2025);
    expect(parseYear("25")).toBeUndefined();
    expect(parseYear(null)).toBeUndefined();
  });
});

describe("matrix lines", () => {
  it("orders cost type, main, rows and total, with the drill-down filter per row", () => {
    const lines = matrixLines(EXPENSES, new Set());
    expect(lines.map((line) => [line.type, line.label])).toEqual([
      ["group", "Fixkosten"],
      ["main", "Wohnen"],
      ["group", "Variable Ausgaben"],
      ["main", "Lebensmittel"],
      ["sub", "Supermarkt"],
      ["sub", "Bäckerei"],
      ["sub", "(ohne Unterkategorie)"],
      ["total", "Summe Ausgaben"],
    ]);
    expect(lines[0]!.cell).toMatchObject({ costType: "fixed" });
    expect(lines[3]!.cell).toMatchObject({ mainCategoryId: 10, group: "variable" });
    expect(lines[4]!.cell).toMatchObject({ categoryId: 11, label: "Lebensmittel › Supermarkt" });
    expect(lines[6]!.cell).toMatchObject({ categoryId: 10 });
    expect(lines[5]!.archived).toBe(true);
    expect(lines.at(-1)!.cell).toEqual({ label: "Alle Ausgaben" });
  });

  it("folds a main; a main with only its own row has nothing to fold", () => {
    const lines = matrixLines(EXPENSES, new Set([10]));
    expect(lines.filter((line) => line.type === "sub")).toEqual([]);
    expect(lines.find((line) => line.label === "Lebensmittel")!.open).toBe(false);
    expect(lines.find((line) => line.label === "Wohnen")!.open).toBeUndefined();
    expect(foldableMains(EXPENSES)).toEqual([10]);
  });

  it("gives income no group row", () => {
    expect(matrixLines(INCOME, new Set()).map((line) => line.type)).toEqual([
      "main",
      "main",
      "total",
    ]);
  });

  it("turns a cell into the request filter and a stable key", () => {
    const cell = { categoryId: 11, month: 3, label: "x" };
    expect(cellQuery(cell)).toEqual({
      month: 3,
      costType: undefined,
      mainCategoryId: undefined,
      categoryId: 11,
    });
    expect(cellKey(cell)).toBe("3:::11");
    expect(cellKey({ costType: "fixed", label: "x" })).toBe("y:fixed::");
    expect(cellKey(undefined)).toBe("");
  });

  it("formats cells in euros without sign, a dash for zero, a minus for a refund surplus", () => {
    expect(formatMatrix(123456)).toBe("1.234,56");
    expect(formatMatrix(5)).toBe("0,05");
    expect(formatMatrix(0)).toBe("–");
    expect(formatMatrix(-990)).toBe("−9,90");
  });
});

describe("overview figures", () => {
  it("computes income, expenses and result per month", () => {
    const months = monthResults(INCOME, EXPENSES);
    expect(months).toHaveLength(12);
    expect(months[0]).toEqual({
      month: 1,
      income: 250000,
      expense: 112000,
      result: 138000,
      planned: 0,
    });
    expect(months[11]).toEqual({ month: 12, income: 0, expense: 0, result: 0, planned: 0 });
  });

  it("splits fixed and variable for the year or a month", () => {
    expect(costTypeSplit(EXPENSES)).toEqual({ fixed: 240000, variable: 59500 });
    expect(costTypeSplit(EXPENSES, 2)).toEqual({ fixed: 80000, variable: 26000 });
    expect(percent(240000, 299500)).toBe(80);
    expect(percent(1, 0)).toBe(0);
  });

  it("finds the biggest income main and the rest", () => {
    expect(biggestMain(INCOME)).toEqual({ name: "Gehalt", value: 750000, rest: 5000 });
  });

  it("lists only mains and rows with a value in the period", () => {
    const march = periodMains(EXPENSES, 3);
    expect(march[1]!.mains[0]!.rows.map((entry) => entry.label)).toEqual(["Bäckerei"]);
    const december = periodMains(EXPENSES, 12);
    expect(december.every((group) => group.mains.length === 0)).toBe(true);
  });

  it("starts phones on the current month, or the last month with data of a past year", () => {
    expect(initialMonth(EXPENSES, new Date(2026, 10, 17))).toBe(11);
    expect(initialMonth(EXPENSES, new Date(2027, 0, 5))).toBe(3);
    expect(initialMonth({ ...EXPENSES, total: amounts() }, new Date(2027, 0, 5))).toBe(12);
  });
});

describe("chart axis", () => {
  it("uses nice steps that reach the maximum", () => {
    expect(axisTicks(380000)).toEqual([0, 100000, 200000, 300000, 400000]);
    expect(axisTicks(250000)).toEqual([0, 80000, 160000, 240000, 320000]);
    expect(axisTicks(0)).toEqual([0, 25000, 50000, 75000, 100000]);
    expect(formatAxis(300000)).toBe("3.000");
  });
});

describe("planned wishlist line (WP-48)", () => {
  const report = withPlanned(3);
  const planned = report.planned!;

  it("puts the planned row last in its main and marks the totals that include it", () => {
    const lines = matrixLines(report, new Set());
    expect(lines.map((line) => [line.type, line.label, line.plannedMonth])).toEqual([
      ["group", "Fixkosten", undefined],
      ["main", "Wohnen", undefined],
      ["group", "Variable Ausgaben", 3],
      ["main", "Lebensmittel", 3],
      ["sub", "Supermarkt", undefined],
      ["sub", "Bäckerei", undefined],
      ["sub", "(ohne Unterkategorie)", undefined],
      ["planned", "Wunschliste (geplant)", 3],
      ["total", "Summe Ausgaben", 3],
    ]);
    const row = lines.find((line) => line.type === "planned")!;
    expect(row.key).toBe("p-11");
    expect(row.cell).toMatchObject({ categoryId: 11, planned: true });
    expect(cellKey({ ...row.cell, month: 3 })).toBe("p:3:::11");
  });

  it("knows which cells include the planned amount", () => {
    expect(includesPlanned(planned, { month: 3 })).toBe(true);
    expect(includesPlanned(planned, {})).toBe(true);
    expect(includesPlanned(planned, { month: 2 })).toBe(false);
    expect(includesPlanned(planned, { costType: "variable" })).toBe(true);
    expect(includesPlanned(planned, { costType: "fixed" })).toBe(false);
    expect(includesPlanned(planned, { mainCategoryId: 10, month: 3 })).toBe(true);
    expect(includesPlanned(planned, { mainCategoryId: 20 })).toBe(false);
    // The category's own row is bookings only
    expect(includesPlanned(planned, { categoryId: 11, month: 3 })).toBe(false);
    expect(includesPlanned(planned, { categoryId: 11, month: 3, planned: true })).toBe(true);
    expect(includesPlanned(undefined, {})).toBe(false);
  });

  it("reports the planned part of the month's expenses", () => {
    const months = monthResults(INCOME, report);
    expect(months[2]).toMatchObject({ expense: 81500 + 42000, planned: 42000 });
    expect(months[1]!.planned).toBe(0);
  });
});
