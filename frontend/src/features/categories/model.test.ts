import { describe, expect, it } from "vitest";
import { TREES } from "../../test/fakeApi";
import { categoryNameError, findCategory, hasCostType, subcategoryCount } from "./model";

describe("findCategory", () => {
  it("finds main categories and subcategories with their main", () => {
    expect(findCategory(TREES, 20)?.category.name).toBe("Wohnen");
    expect(findCategory(TREES, 20)?.main).toBeUndefined();
    const sub = findCategory(TREES, 12);
    expect(sub?.category.name).toBe("Bäckerei");
    expect(sub?.main?.name).toBe("Lebensmittel");
    expect(findCategory(TREES, 40)?.category.kind).toBe("income");
    expect(findCategory(TREES, 999)).toBeUndefined();
  });
});

describe("categoryNameError", () => {
  it("rejects a slash, an empty name and more than 60 characters", () => {
    expect(categoryNameError("Auto/Bahn")).toBe("Ein Kategoriename darf kein „/“ enthalten.");
    expect(categoryNameError(" ")).toBe("Bitte einen Namen eingeben.");
    expect(categoryNameError("x".repeat(61))).toBe("Höchstens 60 Zeichen.");
    expect(categoryNameError("Essen & Trinken")).toBeUndefined();
  });
});

describe("hasCostType", () => {
  it("is true for expense main categories only", () => {
    expect(hasCostType("expense", true)).toBe(true);
    expect(hasCostType("expense", false)).toBe(false);
    expect(hasCostType("income", true)).toBe(false);
  });
});

describe("subcategoryCount", () => {
  it("counts in German", () => {
    const [lebensmittel, wohnen] = TREES.expense;
    expect(subcategoryCount(lebensmittel!)).toBe("2 Unterkategorien");
    expect(subcategoryCount(wohnen!)).toBe("");
    expect(
      subcategoryCount({
        ...lebensmittel!,
        subcategories: lebensmittel!.subcategories.slice(0, 1),
      }),
    ).toBe("1 Unterkategorie");
  });
});
