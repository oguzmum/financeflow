import { describe, expect, it } from "vitest";
import { ACCOUNTS } from "../../test/fakeApi";
import { TOTAL_PROJECTION } from "./fixtures";
import {
  balanceTicks,
  basisLabel,
  horizonLabel,
  parseHorizon,
  parseView,
  partBalance,
  pickerGroups,
  viewParam,
} from "./model";

describe("projection model", () => {
  it("reads and writes the view in the URL", () => {
    expect(parseView(undefined)).toEqual({ group: "total" });
    expect(parseView("liquide")).toEqual({ group: "liquid" });
    expect(parseView("depots")).toEqual({ group: "brokerage" });
    expect(parseView("konto-12")).toEqual({ account: 12 });
    expect(parseView("konto-x")).toEqual({ group: "total" });
    expect(viewParam({ account: 3 })).toBe("konto-3");
    expect(viewParam({ group: "total" })).toBe("gesamt");
  });

  it("offers 6, 12, 24 and 60 months, default 12", () => {
    expect(parseHorizon("24")).toBe("24");
    expect(parseHorizon("7")).toBe("12");
    expect(parseHorizon(null)).toBe("12");
    expect(horizonLabel(12)).toBe("In 12 Monaten");
    expect(horizonLabel(6)).toBe("In 6 Monaten");
    expect(horizonLabel(60)).toBe("In 5 Jahren");
  });

  it("groups the open accounts of the scope by main account", () => {
    const groups = pickerGroups(ACCOUNTS, "private");
    expect(groups.map((g) => g.label)).toEqual(["Summen", "Girokonto", "Weitere Konten"]);
    expect(groups[0]!.options.map((o) => o.label)).toEqual(["Gesamtvermögen", "Liquide", "Depots"]);
    expect(groups[1]!.options.map((o) => o.label)).toEqual(["Girokonto", "↳ Tagesgeld"]);
    // the closed account is left out
    expect(groups[2]!.options.map((o) => o.label)).toEqual(["Bargeld"]);
    expect(pickerGroups(ACCOUNTS, "business").map((g) => g.label)).toEqual(["Summen"]);
  });

  it("labels the basis of the variable spending", () => {
    expect(basisLabel("2026-05-01", "2026-10-31")).toBe("Mai–Okt 2026");
    expect(basisLabel("2025-12-01", "2026-05-31")).toBe("Dez 2025–Mai 2026");
    expect(basisLabel("2026-10-01", "2026-10-31")).toBe("Okt 2026");
  });

  it("splits a sum into Liquide and Depots", () => {
    expect(partBalance(TOTAL_PROJECTION, "liquid", "start")).toBe(620000);
    expect(partBalance(TOTAL_PROJECTION, "brokerage", "end")).toBe(550000);
  });

  it("scales the axis to include 0 and negative balances", () => {
    expect(balanceTicks([0, 300000])).toEqual([0, 80000, 160000, 240000, 320000]);
    const ticks = balanceTicks([-40000, 125000]);
    expect(ticks[0]).toBeLessThanOrEqual(-40000);
    expect(ticks).toContain(0);
    expect(ticks.at(-1)).toBeGreaterThanOrEqual(125000);
    expect(balanceTicks([0])).toEqual([0, 25000]);
  });
});
