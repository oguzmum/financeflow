import { describe, expect, it } from "vitest";
import type { FinancingPayment } from "../../api/types";
import {
  emptyFinancingForm,
  formatRate,
  groupByYear,
  initiallyOpenYears,
  paidShare,
  parseRate,
  rowLabel,
  validateFinancingForm,
} from "./model";

const row = (dueDate: string, partial: Partial<FinancingPayment> = {}): FinancingPayment => ({
  dueDate,
  kind: "installment",
  payment: 100,
  interest: 1,
  principal: 99,
  remaining: 1000,
  status: "planned",
  assumed: false,
  last: false,
  balloon: false,
  ...partial,
});

describe("rates", () => {
  it("parses German and plain rates, 0 included", () => {
    expect(parseRate("4,99")).toBe(4.99);
    expect(parseRate("4.99")).toBe(4.99);
    expect(parseRate("3,600 %")).toBe(3.6);
    expect(parseRate("0")).toBe(0);
    expect(parseRate("31")).toBeNull();
    expect(parseRate("1,2345")).toBeNull();
    expect(parseRate("")).toBeNull();
  });

  it("formats with three decimals", () => {
    expect(formatRate(3.99)).toBe("3,990 %");
  });
});

describe("form", () => {
  const filled = {
    ...emptyFinancingForm("1"),
    name: " Auto ",
    categoryId: "20",
    principal: "12.000",
    interestRate: "0",
    installment: "250",
    firstDueDate: "2027-01-15",
  };

  it("builds the request body with optional fields left out", () => {
    expect(validateFinancingForm(filled).input).toEqual({
      name: "Auto",
      accountId: 1,
      categoryId: 20,
      principal: 1200000,
      interestRate: 0,
      installment: 25000,
      firstDueDate: "2027-01-15",
    });
  });

  it("needs fixed-rate end and follow-up rate together", () => {
    expect(validateFinancingForm({ ...filled, fixedRateEnd: "2030-12-31" }).errors).toEqual({
      followUpRate: "Bitte einen angenommenen Anschlusszins eingeben.",
    });
    expect(validateFinancingForm({ ...filled, followUpRate: "4" }).errors).toEqual({
      fixedRateEnd: "Bitte das Ende der Zinsbindung eingeben.",
    });
    expect(
      validateFinancingForm({
        ...filled,
        fixedRateEnd: "2030-12-31",
        followUpRate: "4,5",
        remainingToday: "0",
      }).input,
    ).toMatchObject({ fixedRateEnd: "2030-12-31", followUpRate: 4.5, remainingToday: 0 });
  });

  it("rejects a last payment before the first", () => {
    expect(validateFinancingForm({ ...filled, lastDueDate: "2026-12-15" }).errors).toEqual({
      lastDueDate: "Die Schlussrate liegt vor der ersten Rate.",
    });
  });
});

describe("one-off payment", () => {
  const once = {
    ...emptyFinancingForm("1"),
    mode: "once" as const,
    name: "BAföG",
    categoryId: "20",
    principal: "7.900",
    firstDueDate: "2999-09-30",
  };

  it("sends no rate and no interest, due once; leftovers of the rate fields don't count", () => {
    expect(validateFinancingForm({ ...once, installment: "250", followUpRate: "4" }).input).toEqual(
      {
        name: "BAföG",
        accountId: 1,
        categoryId: 20,
        principal: 790000,
        interestRate: 0,
        installment: 0,
        firstDueDate: "2999-09-30",
        lastDueDate: "2999-09-30",
      },
    );
  });

  it("needs a date from today on; monthly rates still can't be 0", () => {
    expect(validateFinancingForm({ ...once, firstDueDate: "" }).errors).toHaveProperty(
      "firstDueDate",
    );
    expect(validateFinancingForm({ ...once, firstDueDate: "2020-01-01" }).errors).toHaveProperty(
      "firstDueDate",
    );
    expect(
      validateFinancingForm({ ...once, mode: "installments", interestRate: "0", installment: "0" })
        .errors,
    ).toHaveProperty("installment");
  });
});

describe("schedule views", () => {
  it("groups by year with counts, end balance and flags", () => {
    const groups = groupByYear([
      row("2026-11-01", { status: "booked", remaining: 900 }),
      row("2026-12-01", { remaining: 800 }),
      row("2027-01-01", { kind: "extra", remaining: 300 }),
      row("2027-01-01", { assumed: true, remaining: 200 }),
    ]);
    expect(groups.map((g) => [g.year, g.installments, g.extras, g.remainingEnd])).toEqual([
      [2026, 2, 0, 800],
      [2027, 1, 1, 200],
    ]);
    expect(groups[0]!.allBooked).toBe(false);
    expect(groups[1]!.assumed).toBe(true);
  });

  it("opens all years of a short plan, else the year of the next payment", () => {
    const short = groupByYear([row("2026-12-01"), row("2027-01-01")]);
    expect([...initiallyOpenYears(short, "2026-11-25")]).toEqual([2026, 2027]);
    const long = groupByYear([row("2025-12-01"), row("2026-12-01"), row("2027-12-01")]);
    expect([...initiallyOpenYears(long, "2026-11-25")]).toEqual([2026]);
    expect([...initiallyOpenYears(long, "2028-01-01")]).toEqual([2027]);
  });

  it("labels special rows", () => {
    expect(rowLabel(row("2027-01-01", { kind: "extra" }))).toBe("Sondertilgung");
    expect(rowLabel(row("2027-01-01", { balloon: true, last: true }))).toBe("Schlussrate");
    expect(rowLabel(row("2027-01-01", { last: true }))).toBe("Letzte Rate");
    expect(rowLabel(row("2027-01-01"))).toBeUndefined();
  });

  it("computes the paid share, bounded to 0–1", () => {
    expect(paidShare({ principal: 1000, remainingToday: 250 })).toBe(0.75);
    expect(paidShare({ principal: 1000, remainingToday: 1200 })).toBe(0);
  });
});
