/**
 * Pure logic behind merge, move, split and re-assign (WP-45, ADR-0004 rules 6-8): which categories a picker offers,
 * the typed-name confirmation, the guard and the German texts of preview and toast. No React here.
 */
import type {
  Booking,
  Category,
  CategoryTrees,
  CostTypeChange,
  RestructureGuard,
  RestructurePreview,
} from "../../api/types";
import { formatAmount } from "../../lib/format";
import { type Cents, cents } from "../../lib/money";

/** One `<optgroup>` of a category picker: a main category and the choosable categories under it. */
export type PickerGroup = { main: Category; options: Category[] };

/** At most this many bookings per re-assignment (the API's limit). */
export const REASSIGN_MAX = 5000;

const active = (category: Category) => !category.archived;

/**
 * Merge targets for `source` (same kind, active): every category except the source and its subcategories. A main
 * category with subcategories can only go into another main category (two levels).
 */
export function mergeTargets(trees: CategoryTrees, source: Category): PickerGroup[] {
  const isMainWithSubs = source.parentId === undefined && source.subcategories.length > 0;
  return trees[source.kind]
    .filter((main) => active(main) && main.id !== source.id)
    .map((main) => ({
      main,
      options: [
        main,
        ...(isMainWithSubs
          ? []
          : main.subcategories.filter((s) => active(s) && s.id !== source.id)),
      ],
    }));
}

/** New main categories for a subcategory: active mains of the same kind except its current one. */
export function moveTargets(trees: CategoryTrees, sub: Category): Category[] {
  return trees[sub.kind].filter((main) => active(main) && main.id !== sub.parentId);
}

/** Re-assign targets: every active category of the same kind except the source itself. */
export function reassignTargets(trees: CategoryTrees, source: Category): PickerGroup[] {
  return trees[source.kind]
    .filter(active)
    .map((main) => ({
      main,
      options: [main, ...main.subcategories.filter(active)].filter((c) => c.id !== source.id),
    }))
    .filter((group) => group.options.length > 0);
}

/** A name clash under the new main category (case-insensitive, as the server checks). */
export function nameClash(main: Category, name: string): boolean {
  const lower = name.trim().toLowerCase();
  return main.subcategories.some((sub) => sub.name.trim().toLowerCase() === lower);
}

/** The merge is confirmed by typing the source's name (trimmed, case matters). */
export function confirmed(typed: string, name: string): boolean {
  return typed.trim() === name.trim();
}

/** The preview's counts, sent back with the real call so a stale preview fails with 409. */
export function guardOf(preview: RestructurePreview): RestructureGuard {
  return {
    bookingCount: preview.bookings.count,
    bookingSum: preview.bookings.sum,
    standingOrders: preview.standingOrders,
    financings: preview.financings,
  };
}

/** "1 Buchung", "312 Buchungen" */
export function bookingCount(n: number): string {
  return n === 1 ? "1 Buchung" : `${n.toLocaleString("de-DE")} Buchungen`;
}

const COST_WORD = { fixed: "fix", variable: "variabel" } as const;

/** "23 Buchungen wechseln von fix zu variabel" */
export function costTypeWarning(change: CostTypeChange): string {
  const verb = change.bookings === 1 ? "wechselt" : "wechseln";
  return `${bookingCount(change.bookings)} ${verb} von ${COST_WORD[change.from]} zu ${COST_WORD[change.to]}`;
}

/** "Summen von „Freizeit“ und „Kultur“ verschieben sich, die Jahressumme bleibt gleich." */
export function shiftNote(preview: RestructurePreview): string {
  if (preview.shiftingMains.length === 0) {
    return "Keine Summe einer Hauptkategorie ändert sich.";
  }
  const names = preview.shiftingMains.map((name) => `„${name}“`).join(" und ");
  return `Summen von ${names} verschieben sich, die Jahressumme bleibt gleich.`;
}

/** The last segment of "Main › Sub": the name the user sees in the tree. */
export function shortName(path: string): string {
  const parts = path.split(" › ");
  return parts[parts.length - 1]!;
}

/** Toast after a merge: "312 Buchungen nach „Freizeit“ verschoben, „Hobby“ gelöscht." */
export function mergeDone(preview: RestructurePreview): string {
  return `${bookingCount(preview.bookings.count)} nach „${preview.target.name}“ verschoben, „${shortName(preview.source.name)}“ gelöscht.`;
}

/** Toast after a move: "„Friseur“ liegt jetzt unter „Gesundheit“ (12 Buchungen)." */
export function moveDone(preview: RestructurePreview): string {
  return `„${shortName(preview.source.name)}“ liegt jetzt unter „${preview.target.name}“ (${bookingCount(preview.bookings.count)}).`;
}

/** Toast after a re-assignment: "40 Buchungen nach „Freizeit › Kino“ umgebucht." */
export function reassignDone(preview: RestructurePreview): string {
  return `${bookingCount(preview.bookings.count)} nach „${preview.target.name}“ umgebucht.`;
}

/** Sum of the ticked bookings, live while ticking. */
export function selectionSum(bookings: readonly Booking[], ticked: ReadonlySet<number>): Cents {
  return cents(
    bookings.reduce((sum, booking) => (ticked.has(booking.id) ? sum + booking.amount : sum), 0),
  );
}

/** "1.234,56 €" (unsigned) */
export function money(value: number): string {
  return formatAmount(cents(value));
}

/** Split step 1: 2–5 new names, unique (case-insensitive), none clashing with the siblings. */
export function splitNamesError(
  names: readonly string[],
  siblings: readonly Category[],
): string | undefined {
  const filled = names.map((name) => name.trim()).filter((name) => name !== "");
  if (filled.length < 2) return "Mindestens zwei neue Kategorien eintragen.";
  if (filled.length > 5) return "Höchstens fünf neue Kategorien.";
  const lower = filled.map((name) => name.toLowerCase());
  if (new Set(lower).size !== lower.length) return "Jeder Name darf nur einmal vorkommen.";
  const taken = siblings.find((s) => lower.includes(s.name.trim().toLowerCase()));
  if (taken) return `„${taken.name}“ gibt es hier schon.`;
  if (filled.some((name) => name.includes("/")))
    return "Ein Kategoriename darf kein „/“ enthalten.";
  if (filled.some((name) => name.length > 60)) return "Ein Name hat höchstens 60 Zeichen.";
  return undefined;
}

/** A remembered category choice that no longer exists falls back to `fallback` (e.g. after a merge). */
export function existingChoice(
  trees: CategoryTrees | undefined,
  choice: string,
  fallback: string,
): string {
  if (!trees || choice === fallback || choice === "") return choice;
  const id = Number(choice);
  const exists = [...trees.expense, ...trees.income].some(
    (main) => main.id === id || main.subcategories.some((sub) => sub.id === id),
  );
  return exists ? choice : fallback;
}
