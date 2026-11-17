/**
 * Pure logic behind the category screen (WP-29): labels, lookup in the trees and the name check. No React here.
 */
import type { Category, CategoryKind, CategoryTrees, CostType } from "../../api/types";
import { nameError } from "../accounts/model";

export const CATEGORY_KIND_LABEL: Record<CategoryKind, string> = {
  expense: "Ausgaben",
  income: "Einnahmen",
};

export const COST_TYPE_LABEL: Record<CostType, string> = {
  fixed: "Fixkosten",
  variable: "Variabel",
};

export const COST_TYPES: readonly CostType[] = ["fixed", "variable"];

/** A category found by ID, with its main category when it is a subcategory. */
export type Located = { category: Category; main?: Category };

export function findCategory(trees: CategoryTrees, id: number): Located | undefined {
  for (const main of [...trees.expense, ...trees.income]) {
    if (main.id === id) return { category: main };
    const sub = main.subcategories.find((category) => category.id === id);
    if (sub) return { category: sub, main };
  }
  return undefined;
}

/**
 * Same rules as the contract: 1–60 characters, no "/" (the migration file addresses categories by name path,
 * `Ausgabe/Wohnen/Miete`, ADR-0004 rule 14). `undefined` when the name is fine.
 */
export function categoryNameError(name: string): string | undefined {
  if (name.includes("/")) return "Ein Kategoriename darf kein „/“ enthalten.";
  return nameError(name);
}

/** True when a cost type belongs on this category: expense main categories only (FR-CAT-2). */
export function hasCostType(kind: CategoryKind, isMain: boolean): boolean {
  return kind === "expense" && isMain;
}

/** "3 Unterkategorien", "1 Unterkategorie", "" */
export function subcategoryCount(main: Category): string {
  const n = main.subcategories.length;
  if (n === 0) return "";
  return n === 1 ? "1 Unterkategorie" : `${n} Unterkategorien`;
}
