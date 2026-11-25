import { describe, expect, it } from "vitest";
import { TREES } from "../../test/fakeApi";
import { wish } from "./fixtures";
import {
  categoryLabel,
  emptyWishForm,
  expenseCategoryOptions,
  formFromItem,
  parseView,
  priceDiff,
  toInput,
  toSettings,
  validateSettings,
  validateWish,
  visibleItems,
  writeView,
} from "./model";

const TODAY = "2026-11-25";

describe("list view", () => {
  const items = [
    wish({ id: 1, name: "Zelt", priority: "low", addedOn: "2025-01-01", ageDays: 693 }),
    wish({ id: 2, name: "Akkuschrauber", priority: "high", addedOn: "2026-06-01", ageDays: 177 }),
    wish({ id: 3, name: "Bücherregal", priority: "high", addedOn: "2026-02-01", ageDays: 297 }),
    wish({
      id: 4,
      name: "Monitor",
      price: 30000,
      expectedPrice: 22000,
      reason: "Homeoffice",
      ageDays: 10,
      addedOn: "2026-11-15",
    }),
  ];
  const names = (view: Parameters<typeof visibleItems>[1]) =>
    visibleItems(items, view).map((item) => item.name);

  it("sorts by priority (oldest first within), age, counted price and name", () => {
    const base = parseView(new URLSearchParams());
    expect(names(base)).toEqual(["Bücherregal", "Akkuschrauber", "Monitor", "Zelt"]);
    expect(names({ ...base, sort: "age" })).toEqual([
      "Zelt",
      "Bücherregal",
      "Akkuschrauber",
      "Monitor",
    ]);
    expect(names({ ...base, sort: "price" })[0]).toBe("Monitor");
    expect(names({ ...base, sort: "name" })).toEqual([
      "Akkuschrauber",
      "Bücherregal",
      "Monitor",
      "Zelt",
    ]);
  });

  it("filters by priority and searches name, reason and note", () => {
    const base = parseView(new URLSearchParams());
    expect(names({ ...base, priority: "high" })).toEqual(["Bücherregal", "Akkuschrauber"]);
    expect(names({ ...base, query: "homeOFFICE" })).toEqual(["Monitor"]);
    expect(names({ ...base, query: "regal" })).toEqual(["Bücherregal"]);
    expect(names({ ...base, query: "nichts" })).toEqual([]);
  });

  it("reads and writes the view as German URL params, defaults left out", () => {
    const view = parseView(new URLSearchParams("status=gekauft&sort=preis&prio=hoch&q=rad"));
    expect(view).toEqual({ status: "bought", sort: "price", priority: "high", query: "rad" });
    expect(writeView(new URLSearchParams("x=1"), view).toString()).toBe(
      "x=1&status=gekauft&sort=preis&prio=hoch&q=rad",
    );
    expect(
      writeView(new URLSearchParams("status=gekauft"), {
        status: "open",
        sort: "priority",
        query: " ",
      }).toString(),
    ).toBe("");
    expect(parseView(new URLSearchParams("status=kaputt&sort=quatsch"))).toMatchObject({
      status: "open",
      sort: "priority",
    });
  });

  it("computes the difference between paid and list price", () => {
    expect(priceDiff(wish({ id: 1, name: "x", price: 10000, paidPrice: 8500 }))).toBe(-1500);
    expect(priceDiff(wish({ id: 1, name: "x", price: 10000, paidPrice: 11000 }))).toBe(1000);
  });
});

describe("wish form", () => {
  it("validates like the contract", () => {
    const form = { ...emptyWishForm(TODAY), name: " ", price: "0" };
    expect(validateWish(form, TODAY)).toMatchObject({
      name: "Name fehlt.",
      price: expect.any(String),
    });
    expect(
      validateWish(
        {
          ...emptyWishForm(TODAY),
          name: "Lampe",
          price: "49,90",
          expectedPrice: "-1",
          addedOn: "2026-12-01",
          url: "ftp://x",
        },
        TODAY,
      ),
    ).toEqual({
      expectedPrice: expect.any(String),
      addedOn: "Darf nicht in der Zukunft liegen.",
      url: "Ein Link mit http:// oder https://.",
    });
    expect(
      validateWish(
        { ...emptyWishForm(TODAY), name: "Lampe", price: "49,90", expectedPrice: "0" },
        TODAY,
      ),
    ).toEqual({});
  });

  it("checks the purchase fields of a bought wish", () => {
    const form = {
      ...emptyWishForm(TODAY),
      name: "Lampe",
      price: "49,90",
      addedOn: "2026-11-01",
      paidPrice: "",
      boughtOn: "2026-10-01",
    };
    expect(validateWish(form, TODAY, true)).toEqual({
      paidPrice: "Betrag ab 0 €.",
      boughtOn: "Liegt vor dem Tag, an dem der Wunsch dazukam.",
    });
  });

  it("round-trips an item into the input", () => {
    const item = wish({
      id: 1,
      name: "Monitor",
      price: 30000,
      expectedPrice: 22000,
      reason: "Homeoffice",
      url: "https://example.org/monitor",
      status: "bought",
      paidPrice: 21000,
      closedOn: "2026-11-20",
    });
    const form = formFromItem(item);
    expect(form).toMatchObject({
      price: "300,00",
      expectedPrice: "220,00",
      boughtOn: "2026-11-20",
    });
    expect(toInput(form, true)).toEqual({
      name: "Monitor",
      price: 30000,
      expectedPrice: 22000,
      addedOn: "2026-10-01",
      reason: "Homeoffice",
      priority: "medium",
      url: "https://example.org/monitor",
      note: undefined,
      excludeFromExpenses: false,
      paidPrice: 21000,
      boughtOn: "2026-11-20",
    });
  });
});

describe("settings", () => {
  it("needs whole days and 'sehr lange' after 'lange'", () => {
    expect(validateSettings({ noticeDays: "90", longDays: "365", categoryId: "" })).toEqual({});
    expect(validateSettings({ noticeDays: "0", longDays: "90", categoryId: "" })).toMatchObject({
      noticeDays: expect.any(String),
    });
    expect(validateSettings({ noticeDays: "90", longDays: "90", categoryId: "" })).toEqual({
      longDays: "Muss größer sein als „lange“.",
    });
    expect(toSettings({ noticeDays: "30", longDays: "200", categoryId: "11" })).toEqual({
      noticeDays: 30,
      longDays: 200,
      plannedCategoryId: 11,
    });
    expect(
      toSettings({ noticeDays: "30", longDays: "200", categoryId: "" }).plannedCategoryId,
    ).toBeUndefined();
  });

  it("offers expense categories, archived only when chosen", () => {
    const labels = expenseCategoryOptions(TREES).map((option) => option.label);
    expect(labels).toEqual([
      "Lebensmittel",
      "Lebensmittel › Supermarkt",
      "Lebensmittel › Bäckerei",
      "Wohnen",
    ]);
    expect(expenseCategoryOptions(TREES, 30).at(-1)!.label).toBe("Zeitschrift (archiviert)");
    expect(categoryLabel(TREES, 11)).toBe("Lebensmittel › Supermarkt");
    expect(categoryLabel(TREES, 999)).toBeUndefined();
  });
});
