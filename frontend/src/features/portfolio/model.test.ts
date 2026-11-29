import { describe, expect, it } from "vitest";
import {
  type PortfolioDepot,
  combine,
  defaultValuationDate,
  formatPrice,
  formatSignedPermille,
  formatUnits,
  gainPermille,
  lastMonthEnd,
  parseUnits,
  unitsInput,
} from "./model";

describe("portfolio model", () => {
  it("parses units with a decimal comma and at most six decimals", () => {
    expect(parseUnits("")).toBeUndefined();
    expect(parseUnits(" 12,5 ")).toBe(12.5);
    expect(parseUnits("1.234,000001")).toBe(1234.000001);
    expect(parseUnits("3")).toBe(3);
    expect(parseUnits("0")).toBeNull();
    expect(parseUnits("0,0000001")).toBeNull();
    expect(parseUnits("-1")).toBeNull();
    expect(parseUnits("1,2,3")).toBeNull();
  });

  it("formats units, prices and signed shares", () => {
    expect(formatUnits(1234.5)).toBe("1.234,5");
    expect(formatUnits(undefined)).toBe("–");
    expect(unitsInput(12.500001)).toBe("12,500001");
    expect(formatPrice(98.7654)).toBe("98,7654 €");
    expect(formatPrice(100)).toBe("100,00 €");
    expect(formatSignedPermille(123)).toBe("+12,3 %");
    expect(formatSignedPermille(-5)).toBe("−0,5 %");
    expect(formatSignedPermille(0)).toBe("±0,0 %");
  });

  it("rounds the gain in ‰ half up and has none without a positive booked balance", () => {
    expect(gainPermille(5, 1000)).toBe(5);
    expect(gainPermille(1, 2000)).toBe(1); // 0.5 ‰ → 1
    expect(gainPermille(-1, 2000)).toBe(-1);
    expect(gainPermille(100, 0)).toBeUndefined();
    expect(gainPermille(100, -5)).toBeUndefined();
  });

  it("defaults a new valuation to the last month end, or today when that one is taken", () => {
    expect(lastMonthEnd("2026-03-10")).toBe("2026-02-28");
    expect(lastMonthEnd("2026-01-05")).toBe("2025-12-31");
    expect(defaultValuationDate("2026-11-25", [])).toBe("2026-10-31");
    expect(defaultValuationDate("2026-11-25", ["2026-10-31"])).toBe("2026-11-25");
  });

  it("sums the depots for Alle Depots", () => {
    const depot = (id: number, market: number, booked: number, asOf?: string): PortfolioDepot => ({
      account: { id, name: `Depot ${id}` },
      bookedBalance: booked,
      marketValue: market,
      basis: asOf ? "valuation" : "booked",
      asOf,
      carriedForward: false,
      flowsSinceValuation: 0,
      gain: market - booked,
      valuationCount: asOf ? 1 : 0,
      positions: [],
    });
    const sum = combine([depot(1, 120000, 100000, "2026-09-30"), depot(2, 50000, 50000)]);
    expect(sum).toEqual({
      marketValue: 170000,
      bookedBalance: 150000,
      gain: 20000,
      gainPermille: 133,
      asOf: "2026-09-30",
      valuated: true,
    });
  });
});
