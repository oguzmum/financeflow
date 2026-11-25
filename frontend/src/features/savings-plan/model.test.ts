import { describe, expect, it } from "vitest";
import { cents } from "../../lib/money";
import {
  formatAxisShort,
  formatPermille,
  formatRate,
  parsePermille,
  parseRatesParam,
  parseReturnParam,
  permilleInput,
  sumProblem,
} from "./model";

describe("savings plan model", () => {
  it("formats and parses percentages in permille", () => {
    expect(formatPermille(125)).toBe("12,5 %");
    expect(formatPermille(1000)).toBe("100,0 %");
    expect(formatPermille(-100)).toBe("−10,0 %");
    expect(permilleInput(70)).toBe("7,0");
    expect(parsePermille("12,5")).toBe(125);
    expect(parsePermille("7")).toBe(70);
    expect(parsePermille(" 0,0 % ")).toBe(0);
    expect(parsePermille("100,1")).toBeNull();
    expect(parsePermille("12,55")).toBeNull();
    expect(parsePermille("abc")).toBeNull();
    expect(parsePermille("-3,5", -100, 200)).toBe(-35);
    expect(parsePermille("−10,1", -100, 200)).toBeNull();
  });

  it("says what is missing from 100 %", () => {
    expect(sumProblem(1000)).toBeNull();
    expect(sumProblem(950)).toBe("noch 5,0 % offen");
    expect(sumProblem(1025)).toBe("2,5 % zu viel");
  });

  it("reads the calculator's URL state", () => {
    expect(parseRatesParam("50000,75000")).toEqual([50000, 75000]);
    expect(parseRatesParam("1,2,3,4,5")).toBeNull();
    expect(parseRatesParam("1,x")).toBeNull();
    expect(parseRatesParam(null)).toBeNull();
    expect(parseReturnParam("-100")).toBe(-100);
    expect(parseReturnParam("201")).toBeNull();
  });

  it("formats rates and chart axes", () => {
    expect(formatRate(cents(50000))).toBe("500 €");
    expect(formatRate(cents(100000))).toBe("1.000 €");
    expect(formatRate(cents(50050))).toBe("500,50 €");
    expect(formatAxisShort(150_000_000)).toBe("1,5 Mio.");
    expect(formatAxisShort(25_000_000)).toBe("250.000");
  });
});
