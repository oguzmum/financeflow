import { describe, expect, it } from "vitest";
import { ACCOUNTS, TREES, booking } from "../../test/fakeApi";
import {
  accountOptions,
  amountText,
  categoryIndex,
  categoryOptions,
  changeKind,
  displayValue,
  emptyForm,
  formFromBooking,
  groupByDay,
  periodRange,
  rowAccounts,
  rowTitle,
  topCategories,
  validateForm,
} from "./model";

const base = { ...emptyForm("2026-11-15", "1"), amount: "42,90", categoryId: "11" };

describe("validateForm", () => {
  it("builds the API input for an expense, trimming texts and leaving blanks out", () => {
    expect(validateForm({ ...base, note: "  Wocheneinkauf ", description: "   " })).toEqual({
      input: {
        kind: "expense",
        date: "2026-11-15",
        amount: 4290,
        accountId: 1,
        categoryId: 11,
        note: "Wocheneinkauf",
      },
    });
  });

  it("builds a transfer without a category", () => {
    const result = validateForm({ ...base, kind: "transfer", toAccountId: "2" });
    expect(result.input).toEqual({
      kind: "transfer",
      date: "2026-11-15",
      amount: 4290,
      accountId: 1,
      toAccountId: 2,
    });
  });

  it("keeps the direction of a correction", () => {
    const result = validateForm({ ...base, kind: "correction", direction: "increase" });
    expect(result.input).toMatchObject({ kind: "correction", direction: "increase" });
    expect(result.input).not.toHaveProperty("categoryId");
  });

  it("reports every missing field in German", () => {
    const result = validateForm({ ...emptyForm(""), amount: "" });
    expect(result.errors).toEqual({
      amount: "Betrag fehlt.",
      accountId: "Konto fehlt.",
      date: "Datum fehlt.",
      categoryId: "Kategorie fehlt. Bitte eine wählen.",
    });
  });

  it("rejects invalid amounts and transfers to the same account", () => {
    expect(validateForm({ ...base, amount: "4,999" }).errors?.amount).toMatch(/ungültig/);
    expect(validateForm({ ...base, amount: "0" }).errors?.amount).toMatch(/ungültig/);
    expect(validateForm({ ...base, kind: "transfer", toAccountId: "" }).errors).toEqual({
      toAccountId: "Zielkonto fehlt. Bitte ein Konto wählen.",
    });
    expect(
      validateForm({ ...base, kind: "transfer", toAccountId: "1" }).errors?.toAccountId,
    ).toMatch(/anderes Konto/);
  });
});

describe("changeKind", () => {
  it("keeps an expense category between expense views, drops it for income and transfers", () => {
    expect(changeKind(base, "income").categoryId).toBe("");
    expect(changeKind(base, "transfer").categoryId).toBe("");
    expect(changeKind(base, "expense").categoryId).toBe("11");
    expect(changeKind(base, "transfer")).toMatchObject({ amount: "42,90", accountId: "1" });
  });

  it("drops the target account when leaving transfer", () => {
    expect(changeKind({ ...base, kind: "transfer", toAccountId: "2" }, "expense").toAccountId).toBe(
      "",
    );
  });
});

describe("formFromBooking", () => {
  it("round-trips through validateForm", () => {
    const original = booking({ id: 7, amount: 123456, note: "x" });
    const form = formFromBooking(original);
    expect(form.amount).toBe("1234,56");
    expect(validateForm(form).input).toEqual({
      kind: "expense",
      date: original.date,
      amount: 123456,
      accountId: 1,
      categoryId: 11,
      note: "x",
    });
  });

  it("formats amounts for the input field", () => {
    expect(amountText(5)).toBe("0,05");
    expect(amountText(100000000)).toBe("1000000,00");
  });
});

describe("pickers", () => {
  it("hides closed accounts unless kept or included, and prefixes sub-accounts", () => {
    expect(accountOptions(ACCOUNTS).map((o) => o.label)).toEqual([
      "Girokonto",
      "Girokonto › Tagesgeld",
      "Bargeld",
    ]);
    expect(accountOptions(ACCOUNTS, { keepId: "4" }).at(-1)?.label).toBe("Altkonto (geschlossen)");
    expect(accountOptions(ACCOUNTS, { includeClosed: true })).toHaveLength(4);
  });

  it("groups categories per main category and hides archived ones unless kept", () => {
    const groups = categoryOptions(TREES, "expense");
    expect(groups.map((g) => g.label)).toEqual(["Lebensmittel", "Wohnen"]);
    expect(groups[0]?.options.map((o) => o.label)).toEqual([
      "Lebensmittel",
      "Lebensmittel › Supermarkt",
      "Lebensmittel › Bäckerei",
    ]);
    expect(categoryOptions(TREES, "expense", "30").at(-1)?.options[0]?.label).toBe(
      "Zeitschrift (archiviert)",
    );
    expect(categoryOptions(TREES, "income")[0]?.label).toBe("Gehalt");
    expect(categoryOptions(TREES, "transfer")).toEqual([]);
  });
});

describe("topCategories", () => {
  it("ranks by count, then by most recent use, skipping archived ones", () => {
    const index = categoryIndex(TREES);
    const bookings = [
      booking({ id: 1, category: { id: 12, main: "Lebensmittel", subcategory: "Bäckerei" } }),
      booking({ id: 2, date: "2026-11-01", category: { id: 20, main: "Wohnen" } }),
      booking({ id: 3, date: "2026-11-10" }),
      booking({ id: 4, date: "2026-11-09" }),
      booking({ id: 5, category: { id: 30, main: "Zeitschrift" } }),
      booking({ id: 6, kind: "transfer", category: undefined }),
    ];
    const top = topCategories(bookings, index, 5);
    expect(top.map((c) => c.id)).toEqual([11, 12, 20]);
    expect(top[0]).toMatchObject({ main: "Lebensmittel", sub: "Supermarkt", costType: "variable" });
    expect(top[2]).toMatchObject({ costType: "fixed" });
    expect(topCategories(bookings, index, 1)).toHaveLength(1);
  });
});

describe("list helpers", () => {
  it("computes periods, including the year change", () => {
    expect(periodRange("all", "2026-01-15")).toEqual({});
    expect(periodRange("thisMonth", "2026-02-10")).toEqual({
      from: "2026-02-01",
      to: "2026-02-28",
    });
    expect(periodRange("thisMonth", "2028-02-10")).toEqual({
      from: "2028-02-01",
      to: "2028-02-29",
    });
    expect(periodRange("lastMonth", "2026-01-15")).toEqual({
      from: "2025-12-01",
      to: "2025-12-31",
    });
    expect(periodRange("lastYear", "2026-06-01")).toEqual({ from: "2025-01-01", to: "2025-12-31" });
  });

  it("groups consecutive bookings by day", () => {
    const groups = groupByDay([
      booking({ id: 1, date: "2026-11-15" }),
      booking({ id: 2, date: "2026-11-15" }),
      booking({ id: 3, date: "2026-11-13" }),
    ]);
    expect(groups.map((g) => [g.date, g.items.length])).toEqual([
      ["2026-11-15", 2],
      ["2026-11-13", 1],
    ]);
  });

  it("describes rows by kind", () => {
    const transfer = booking({
      id: 1,
      kind: "transfer",
      category: undefined,
      toAccount: { id: 2, name: "Tagesgeld" },
    });
    expect(rowTitle(transfer)).toBe("Umbuchung");
    expect(rowAccounts(transfer)).toBe("Girokonto → Tagesgeld");
    expect(rowTitle(booking({ id: 2 }))).toBe("Lebensmittel › Supermarkt");
    expect(rowTitle(booking({ id: 3, category: { id: 20, main: "Wohnen" } }))).toBe("Wohnen");
    const correction = booking({
      id: 4,
      kind: "correction",
      category: undefined,
      direction: "decrease",
    });
    expect(rowTitle(correction)).toBe("Saldokorrektur");
    expect(displayValue(correction)).toBe(-4290);
    expect(displayValue(booking({ id: 5 }))).toBe(4290);
  });
});
