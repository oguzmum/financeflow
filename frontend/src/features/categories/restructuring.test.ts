import { describe, expect, it } from "vitest";
import type { CategoryTrees, RestructurePreview } from "../../api/types";
import { TREES, booking } from "../../test/fakeApi";
import {
  confirmed,
  costTypeWarning,
  existingChoice,
  guardOf,
  mergeDone,
  mergeTargets,
  moveTargets,
  nameClash,
  reassignTargets,
  selectionSum,
  splitNamesError,
} from "./restructuring";

const ids = (groups: { options: { id: number }[] }[]) =>
  groups.flatMap((group) => group.options.map((option) => option.id));

// Lebensmittel (10) › Supermarkt (11), Bäckerei (12); Wohnen (20); Zeitschrift (30, archived); Gehalt (40, income)
const lebensmittel = TREES.expense[0]!;
const supermarkt = lebensmittel.subcategories[0]!;
const wohnen = TREES.expense[1]!;

const PREVIEW: RestructurePreview = {
  source: { id: 11, name: "Lebensmittel › Supermarkt" },
  target: { id: 20, name: "Wohnen" },
  bookings: { count: 312, sum: 123_456, first: "2020-01-02", last: "2026-11-01" },
  standingOrders: 1,
  financings: 0,
  subcategories: [],
  shiftingMains: ["Lebensmittel", "Wohnen"],
  sourceDeleted: true,
};

describe("pickers", () => {
  it("merge: same kind, active, never the source or its subcategories", () => {
    expect(ids(mergeTargets(TREES, lebensmittel))).toEqual([20]); // with subs: mains only
    expect(ids(mergeTargets(TREES, supermarkt))).toEqual([10, 12, 20]);
    expect(ids(mergeTargets(TREES, wohnen))).toEqual([10, 11, 12]); // no subs: into a sub is fine
    expect(ids(mergeTargets(TREES, TREES.income[0]!))).toEqual([]);
  });

  it("move: active mains of the same kind except the current one", () => {
    expect(moveTargets(TREES, supermarkt).map((m) => m.id)).toEqual([20]);
  });

  it("re-assign: every active category of the kind except the source", () => {
    expect(ids(reassignTargets(TREES, lebensmittel))).toEqual([11, 12, 20]);
    expect(ids(reassignTargets(TREES, supermarkt))).toEqual([10, 12, 20]);
  });

  it("finds a name clash ignoring case", () => {
    expect(nameClash(lebensmittel, " bäckerei ")).toBe(true);
    expect(nameClash(wohnen, "Bäckerei")).toBe(false);
  });
});

describe("confirmation and texts", () => {
  it("needs the exact name, spaces around ignored", () => {
    expect(confirmed(" Supermarkt ", "Supermarkt")).toBe(true);
    expect(confirmed("supermarkt", "Supermarkt")).toBe(false);
    expect(confirmed("", "Supermarkt")).toBe(false);
  });

  it("builds the guard from the preview", () => {
    expect(guardOf(PREVIEW)).toEqual({
      bookingCount: 312,
      bookingSum: 123_456,
      standingOrders: 1,
      financings: 0,
    });
  });

  it("words the cost-type warning and the toast", () => {
    expect(costTypeWarning({ bookings: 23, from: "fixed", to: "variable" })).toBe(
      "23 Buchungen wechseln von fix zu variabel",
    );
    expect(costTypeWarning({ bookings: 1, from: "variable", to: "fixed" })).toBe(
      "1 Buchung wechselt von variabel zu fix",
    );
    expect(mergeDone(PREVIEW)).toBe(
      "312 Buchungen nach „Wohnen“ verschoben, „Supermarkt“ gelöscht.",
    );
  });

  it("sums the ticked bookings only", () => {
    const list = [booking({ id: 1, amount: 100 }), booking({ id: 2, amount: 250 })];
    expect(selectionSum(list, new Set([2]))).toBe(250);
    expect(selectionSum(list, new Set())).toBe(0);
  });
});

describe("split names", () => {
  it("needs 2-5 unique names that are free among the siblings", () => {
    expect(splitNamesError(["Kino", ""], [])).toMatch(/Mindestens zwei/);
    expect(splitNamesError(["a", "b", "c", "d", "e", "f"], [])).toMatch(/Höchstens fünf/);
    expect(splitNamesError(["Kino", "kino"], [])).toMatch(/nur einmal/);
    expect(splitNamesError(["Bäckerei", "Markt"], lebensmittel.subcategories)).toMatch(
      /„Bäckerei“ gibt es hier schon/,
    );
    expect(splitNamesError(["A/B", "C"], [])).toMatch(/„\/“/);
    expect(splitNamesError(["Kino", "Theater"], lebensmittel.subcategories)).toBeUndefined();
  });
});

describe("stale category ids", () => {
  const trees: CategoryTrees = TREES;

  it("falls back when the remembered category is gone", () => {
    expect(existingChoice(trees, "11", "all")).toBe("11");
    expect(existingChoice(trees, "999", "all")).toBe("all");
    expect(existingChoice(trees, "all", "all")).toBe("all");
    expect(existingChoice(undefined, "999", "all")).toBe("999"); // not loaded yet: keep
    expect(existingChoice(trees, "999", "")).toBe("");
  });
});
