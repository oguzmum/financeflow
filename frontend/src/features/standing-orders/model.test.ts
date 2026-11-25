import { describe, expect, it } from "vitest";
import type { StandingOrderOverview } from "../../api/types";
import {
  dueDate,
  emptyOrderForm,
  firstDueOnOrAfter,
  formatShare,
  occurrenceAction,
  paidFromLabel,
  parseMonthParam,
  pastAnchorHint,
  scheduleText,
  serverOrderErrors,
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
