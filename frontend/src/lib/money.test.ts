import fc from "fast-check";
import { describe, expect, it } from "vitest";
import { cents, formatCents, parseAmountInput, parseBalanceInput } from "./money";

const NBSP = " ";

describe("cents", () => {
  it("accepts safe integers only", () => {
    expect(cents(614)).toBe(614);
    expect(() => cents(6.14)).toThrow(RangeError);
    expect(() => cents(Number.MAX_SAFE_INTEGER + 1)).toThrow(RangeError);
    expect(() => cents(Number.NaN)).toThrow(RangeError);
  });
});

describe("formatCents", () => {
  // Same cases as the backend's MoneyTest.formatsGerman, so both sides print identical text
  it.each([
    [0, "0,00 €"],
    [5, "0,05 €"],
    [614, "6,14 €"],
    [4600, "46,00 €"],
    [123456, "1.234,56 €"],
    [100000000, "1.000.000,00 €"],
    [-5, "-0,05 €"],
    [-123456, "-1.234,56 €"],
  ])("%i → %s", (value, expected) => {
    expect(formatCents(cents(value))).toBe(expected.replace(" ", NBSP));
  });
});

describe("parseAmountInput", () => {
  it.each([
    ["46", 4600],
    ["12,5", 1250],
    ["6,14", 614],
    ["0,01", 1],
    ["1234,56", 123456],
    ["1.234,56", 123456],
    ["1.234.567", 123456700],
    ["  6,14  ", 614],
    ["6,14 €", 614],
    ["6,14€", 614],
  ])("%s → %i", (text, expected) => {
    expect(parseAmountInput(text)).toBe(expected);
  });

  it.each([
    "",
    "0",
    "0,00",
    "-6,14",
    "+6,14",
    "6,145",
    "6.14",
    "1.23,45",
    "12.34",
    "1,234.56",
    "6,",
    ",5",
    "abc",
    "1e3",
    "6 14",
    "999999999999999999",
  ])("rejects %j", (text) => {
    expect(parseAmountInput(text)).toBeNull();
  });
});

describe("parseBalanceInput", () => {
  it.each([
    ["0", 0],
    ["0,00", 0],
    ["84,50", 8450],
    ["-4,50", -450],
    ["−1.234,56 €", -123456],
    ["- 12", -1200],
  ])("%s → %i", (text, expected) => {
    expect(parseBalanceInput(text)).toBe(expected);
  });

  it.each(["", "-", "+5", "--5", "6,145", "6.14", "abc", "999999999999999999"])(
    "rejects %j",
    (text) => {
      expect(parseBalanceInput(text)).toBeNull();
    },
  );

  it("parses every formatted balance back, negative ones included", () => {
    fc.assert(
      fc.property(fc.integer({ min: -1_000_000_000_000, max: 1_000_000_000_000 }), (value) => {
        expect(parseBalanceInput(formatCents(cents(value)).replace(NBSP, " "))).toBe(value);
      }),
    );
  });
});

describe("properties", () => {
  // Up to 10 billion euros, well inside Number.MAX_SAFE_INTEGER cents
  const positiveCents = fc.integer({ min: 1, max: 1_000_000_000_000 });

  it("formatted amounts parse back to the same cents", () => {
    fc.assert(
      fc.property(positiveCents, (value) => {
        expect(parseAmountInput(formatCents(cents(value)).replace(NBSP, " "))).toBe(value);
      }),
    );
  });

  it("parsing never goes through floating point", () => {
    // euros and cents typed separately must give exactly euros * 100 + cents, e.g. "0,29" → 29 (0.29 * 100 = 28.999…)
    fc.assert(
      fc.property(
        fc.integer({ min: 0, max: 10_000_000_000 }),
        fc.integer({ min: 0, max: 99 }),
        (euros, rest) => {
          fc.pre(euros > 0 || rest > 0);
          const text = `${euros},${String(rest).padStart(2, "0")}`;
          expect(parseAmountInput(text)).toBe(euros * 100 + rest);
        },
      ),
    );
  });
});
