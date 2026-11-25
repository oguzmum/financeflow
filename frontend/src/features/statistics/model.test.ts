import { describe, expect, it } from "vitest";
import { TREES } from "../../test/fakeApi";
import { EXPENSE_STATS, TREND } from "./fixtures";
import {
  changeTone,
  comparisonRows,
  foldShares,
  formatChange,
  formatPercent,
  formatPoints,
  latestMovingAverage,
  parseKind,
  polyline,
  rateLabel,
  trendChoices,
  trendTarget,
  yearLabel,
} from "./model";
import { cents } from "../../lib/money";

describe("statistics model", () => {
  it("reads the kind from the URL, expenses by default", () => {
    expect(parseKind("einnahmen")).toBe("income");
    expect(parseKind("ausgaben")).toBe("expense");
    expect(parseKind(null)).toBe("expense");
    expect(parseKind("income")).toBe("expense");
  });

  it("formats percentages, points and changes with a typographic sign", () => {
    expect(formatPercent(23.2)).toBe("23,2 %");
    expect(formatPercent(-32.5, true)).toBe("−32,5 %");
    expect(formatPercent(13, true)).toBe("+13,0 %");
    expect(formatPoints(4.2)).toBe("+4,2 Pp.");
    expect(formatPoints(-0.2)).toBe("−0,2 Pp.");
    expect(formatChange(cents(39_235)).replace(/\s/g, " ")).toBe("+392,35 €");
    expect(formatChange(cents(-127_255)).replace(/\s/g, " ")).toBe("−1.272,55 €");
    expect(formatChange(cents(0)).replace(/\s/g, " ")).toBe("±0,00 €");
  });

  it("colors more expenses and less income as bad", () => {
    expect(changeTone("expense", 100)).toBe("expense");
    expect(changeTone("expense", -100)).toBe("income");
    expect(changeTone("income", 100)).toBe("income");
    expect(changeTone("income", -100)).toBe("expense");
    expect(changeTone("income", 0)).toBe("neutral");
  });

  it("labels the running year with its cut-off", () => {
    expect(yearLabel(EXPENSE_STATS)).toBe("2026 bis 18.11.");
    expect(yearLabel({ ...EXPENSE_STATS, current: false })).toBe("2026");
  });

  it("folds shares below 2 % into one rest", () => {
    const { shown, rest, restAmount, restPercent } = foldShares(EXPENSE_STATS.shares.mains);
    expect(shown.map((s) => s.name)).toEqual(["Wohnen", "Lebensmittel", "Freizeit", "Abos"]);
    expect(rest.map((s) => s.name)).toEqual(["Gesundheit", "Bildung"]);
    expect(restAmount).toBe(73_812);
    expect(restPercent).toBe(2.8);
    expect(foldShares(EXPENSE_STATS.shares.mains.slice(0, 3)).rest).toEqual([]);
  });

  it("keeps the API's order by change and folds out subcategories on demand", () => {
    const closed = comparisonRows(EXPENSE_STATS, new Set());
    expect(closed.map((r) => r.label)).toEqual([
      "Freizeit",
      "Wohnen",
      "Bildung",
      "Fixkosten",
      "Variable Ausgaben",
      "Gesamt",
    ]);
    // Wohnen has only its own bookings: nothing to fold
    expect(closed[1]!.open).toBeUndefined();
    expect(closed[0]!.open).toBe(false);

    const open = comparisonRows(EXPENSE_STATS, new Set([50]));
    expect(open.slice(0, 3).map((r) => r.label)).toEqual([
      "Freizeit",
      "Restaurants",
      "(ohne Unterkategorie)",
    ]);
    expect(open[1]!.cell).toEqual({
      categoryId: 51,
      label: "Freizeit › Restaurants",
      group: "variable",
    });
    expect(open.at(-1)!.cell).toEqual({ label: "Alle Ausgaben" });
  });

  it("offers all, mains with their subcategories and single mains in the trend picker", () => {
    const choices = trendChoices(TREES, "expense");
    expect(choices.all.label).toBe("Alle Ausgaben");
    expect(choices.groups).toEqual([
      {
        label: "Lebensmittel",
        options: [
          { value: "10", label: "Lebensmittel" },
          { value: "11", label: "↳ Supermarkt" },
          { value: "12", label: "↳ Bäckerei" },
        ],
      },
    ]);
    expect(choices.singles.map((o) => o.label)).toEqual(["Wohnen", "Zeitschrift (archiviert)"]);
    expect(trendChoices(TREES, "income").all.label).toBe("Alle Einnahmen");
  });

  it("maps a trend choice to the drill-down filter", () => {
    expect(trendTarget(TREES, "expense", "all")).toEqual({ label: "Alle Ausgaben" });
    expect(trendTarget(TREES, "expense", "10")).toEqual({
      mainCategoryId: 10,
      label: "Lebensmittel",
    });
    expect(trendTarget(TREES, "expense", "11")).toEqual({
      categoryId: 11,
      label: "Lebensmittel › Supermarkt",
    });
  });

  it("finds the latest moving average and splits lines at gaps", () => {
    expect(latestMovingAverage(TREND.months)).toBe(35_500);
    expect(latestMovingAverage([])).toBeUndefined();
    expect(
      polyline(
        [1, undefined, 2, 3],
        (i) => i,
        (v) => v,
      ),
    ).toEqual(["0.0,1.0", "2.0,2.0 3.0,3.0"]);
  });

  it("calls the business savings rate Ergebnisquote", () => {
    expect(rateLabel("private")).toBe("Sparquote");
    expect(rateLabel("business")).toBe("Ergebnisquote");
  });
});
