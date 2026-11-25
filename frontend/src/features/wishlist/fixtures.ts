import type { WishItem, WishSummary } from "./model";

/** A fictional wish for tests (the repo is public); the counted price follows the expected price. */
export function wish(partial: Partial<WishItem> & Pick<WishItem, "id" | "name">): WishItem {
  const price = partial.price ?? 10000;
  return {
    price,
    countedPrice: partial.expectedPrice ?? price,
    addedOn: "2026-10-01",
    priority: "medium",
    excludeFromExpenses: false,
    status: "open",
    ageDays: 55,
    ageText: "7 Wochen",
    highlight: "none",
    ...partial,
  };
}

export function summary(partial: Partial<WishSummary> = {}): WishSummary {
  return {
    openCount: 0,
    boughtCount: 0,
    droppedCount: 0,
    openListTotal: 0,
    openCountedTotal: 0,
    plannedExpense: 0,
    perPriority: { high: 0, medium: 0, low: 0 },
    boughtYears: [],
    droppedListTotal: 0,
    ...partial,
  };
}
