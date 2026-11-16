import { describe, expect, it } from "vitest";
import {
  formatAmount,
  formatDate,
  formatDayHeading,
  monthName,
  monthShort,
  todayIso,
} from "./format";
import { cents } from "./money";

const NBSP = " ";

describe("formatAmount", () => {
  it("signs income and expense by kind", () => {
    expect(formatAmount(cents(285000), "income")).toBe(`+2.850,00${NBSP}€`);
    expect(formatAmount(cents(4290), "expense")).toBe(`−42,90${NBSP}€`);
  });

  it("flips the sign for negative report values", () => {
    expect(formatAmount(cents(-500), "expense")).toBe(`+5,00${NBSP}€`);
    expect(formatAmount(cents(-500), "income")).toBe(`−5,00${NBSP}€`);
  });

  it("shows transfers without a sign and corrections by direction", () => {
    expect(formatAmount(cents(20000), "transfer")).toBe(`200,00${NBSP}€`);
    expect(formatAmount(cents(1234), "correction")).toBe(`+12,34${NBSP}€`);
    expect(formatAmount(cents(-1240), "correction")).toBe(`\u221212,40${NBSP}€`);
  });

  it("signs neutral values by their own sign, plus only on request", () => {
    expect(formatAmount(cents(2151465))).toBe(`21.514,65${NBSP}€`);
    expect(formatAmount(cents(-100))).toBe(`−1,00${NBSP}€`);
    expect(formatAmount(cents(994035), "neutral", true)).toBe(`+9.940,35${NBSP}€`);
    expect(formatAmount(cents(0), "neutral", true)).toBe(`0,00${NBSP}€`);
  });
});

describe("dates", () => {
  it("formats API dates without a time zone shift", () => {
    expect(formatDate("2026-01-01")).toBe("01.01.2026");
    expect(formatDate("2026-12-31")).toBe("31.12.2026");
  });

  it("formats day headings with a short weekday", () => {
    expect(formatDayHeading("2026-11-15")).toBe("So, 15.11.2026");
    expect(formatDayHeading("2026-11-13")).toBe("Fr, 13.11.2026");
  });

  it("rejects anything but an ISO date", () => {
    expect(() => formatDate("15.11.2026")).toThrow(RangeError);
  });

  it("returns the local calendar day", () => {
    expect(todayIso(new Date(2026, 0, 5, 23, 59))).toBe("2026-01-05");
  });
});

describe("months", () => {
  it("names months in German", () => {
    expect(monthName(3)).toBe("März");
    expect(monthShort(3)).toBe("Mär");
    expect(monthShort(12)).toBe("Dez");
  });

  it("rejects months outside 1..12", () => {
    expect(() => monthName(0)).toThrow(RangeError);
    expect(() => monthShort(13)).toThrow(RangeError);
  });
});
