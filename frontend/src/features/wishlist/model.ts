import type { components } from "../../api/schema";
import type { CategoryTrees } from "../../api/types";
import { type Cents, cents, parseAmountInput, parseBalanceInput } from "../../lib/money";
import { amountText } from "../bookings/model";
import { findCategory } from "../categories/model";

type Schemas = components["schemas"];

export type WishItem = Schemas["WishItem"];
export type WishItemInput = Schemas["WishItemInput"];
export type WishList = Schemas["WishList"];
export type WishSummary = Schemas["WishSummary"];
export type WishPriority = Schemas["WishPriority"];
export type WishStatus = Schemas["WishStatus"];
export type WishHighlight = Schemas["WishHighlight"];
export type WishlistSettings = Schemas["WishlistSettings"];

export const NAME_MAX = 80;
export const REASON_MAX = 200;
export const NOTE_MAX = 2000;
export const URL_MAX = 2000;
export const DAYS_MAX = 3650;

export const PRIORITIES: readonly WishPriority[] = ["high", "medium", "low"];

export const PRIORITY_LABEL: Record<WishPriority, string> = {
  high: "Hoch",
  medium: "Mittel",
  low: "Niedrig",
};

export const STATUS_LABEL: Record<WishStatus, string> = {
  open: "Offen",
  bought: "Gekauft",
  dropped: "Verworfen",
};

export const HIGHLIGHT_LABEL: Record<Exclude<WishHighlight, "none">, string> = {
  notice: "lange",
  long: "sehr lange",
};

// --- URL state ---------------------------------------------------------------------------------------------------------

export type SortKey = "priority" | "age" | "price" | "name";

export const SORT_LABEL: Record<SortKey, string> = {
  priority: "Priorität",
  age: "Alter",
  price: "Preis",
  name: "Name",
};

/** German URL values (`?status=gekauft&sort=preis&prio=hoch&q=rad`), like the report pages. */
const STATUS_PARAM: Record<WishStatus, string> = {
  open: "offen",
  bought: "gekauft",
  dropped: "verworfen",
};
const SORT_PARAM: Record<SortKey, string> = {
  priority: "prioritaet",
  age: "alter",
  price: "preis",
  name: "name",
};
const PRIORITY_PARAM: Record<WishPriority, string> = {
  high: "hoch",
  medium: "mittel",
  low: "niedrig",
};

function fromParam<T extends string>(map: Record<T, string>, value: string | null): T | undefined {
  return (Object.keys(map) as T[]).find((key) => map[key] === value);
}

export type ListView = {
  status: WishStatus;
  sort: SortKey;
  priority?: WishPriority;
  query: string;
};

export function parseView(params: URLSearchParams): ListView {
  return {
    status: fromParam(STATUS_PARAM, params.get("status")) ?? "open",
    sort: fromParam(SORT_PARAM, params.get("sort")) ?? "priority",
    priority: fromParam(PRIORITY_PARAM, params.get("prio")),
    query: params.get("q") ?? "",
  };
}

/** Writes `view` into `params`, leaving defaults out so the plain URL stays `/wunschliste`. */
export function writeView(params: URLSearchParams, view: ListView): URLSearchParams {
  const next = new URLSearchParams(params);
  const set = (key: string, value: string | undefined) =>
    value ? next.set(key, value) : next.delete(key);
  set("status", view.status === "open" ? undefined : STATUS_PARAM[view.status]);
  set("sort", view.sort === "priority" ? undefined : SORT_PARAM[view.sort]);
  set("prio", view.priority && PRIORITY_PARAM[view.priority]);
  set("q", view.query.trim() || undefined);
  return next;
}

export function isFiltered(view: ListView): boolean {
  return view.priority !== undefined || view.query.trim() !== "";
}

// --- list --------------------------------------------------------------------------------------------------------------

const PRIORITY_RANK: Record<WishPriority, number> = { high: 0, medium: 1, low: 2 };

function matches(item: WishItem, query: string): boolean {
  const needle = query.trim().toLocaleLowerCase("de");
  if (!needle) return true;
  return [item.name, item.reason, item.note, item.dropReason]
    .filter((text): text is string => text !== undefined)
    .some((text) => text.toLocaleLowerCase("de").includes(needle));
}

const byName = (a: WishItem, b: WishItem) => a.name.localeCompare(b.name, "de");
const oldestFirst = (a: WishItem, b: WishItem) => a.addedOn.localeCompare(b.addedOn) || a.id - b.id;

/**
 * Filters and sorts a status list. Priority (default): high first, then the oldest wish first. Age: longest on the
 * list first. Price: highest counted price first. Name: alphabetical.
 */
export function visibleItems(items: readonly WishItem[], view: ListView): WishItem[] {
  const compare: Record<SortKey, (a: WishItem, b: WishItem) => number> = {
    priority: (a, b) => PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority] || oldestFirst(a, b),
    age: (a, b) => b.ageDays - a.ageDays || oldestFirst(a, b),
    price: (a, b) => b.countedPrice - a.countedPrice || byName(a, b),
    name: (a, b) => byName(a, b) || a.id - b.id,
  };
  return items
    .filter((item) => view.priority === undefined || item.priority === view.priority)
    .filter((item) => matches(item, view.query))
    .sort(compare[view.sort]);
}

export function countFor(summary: WishSummary, status: WishStatus): number {
  return status === "open"
    ? summary.openCount
    : status === "bought"
      ? summary.boughtCount
      : summary.droppedCount;
}

/** `paid − price`: negative = cheaper than the list price (shown green), positive = more expensive (red). */
export function priceDiff(item: WishItem): Cents {
  return cents((item.paidPrice ?? item.price) - item.price);
}

export function wishCount(count: number): string {
  return count === 1 ? "1 Wunsch" : `${count} Wünsche`;
}

/** "Sonstiges" or "Freizeit › Hobby" for the planned category, `undefined` if it is unknown. */
export function categoryLabel(trees: CategoryTrees | undefined, id: number | undefined) {
  if (!trees || id === undefined) return undefined;
  const found = findCategory(trees, id);
  if (!found) return undefined;
  return found.main ? `${found.main.name} › ${found.category.name}` : found.category.name;
}

/** Expense categories for the settings picker, "Main" and "Main › Sub"; archived ones only if already chosen. */
export function expenseCategoryOptions(trees: CategoryTrees, keepId?: number) {
  return trees.expense.flatMap((main) =>
    [main, ...main.subcategories]
      .filter((category) => !category.archived || category.id === keepId)
      .map((category) => ({
        value: String(category.id),
        label:
          (category === main ? main.name : `${main.name} › ${category.name}`) +
          (category.archived ? " (archiviert)" : ""),
      })),
  );
}

// --- forms -------------------------------------------------------------------------------------------------------------

export type WishForm = {
  name: string;
  price: string;
  expectedPrice: string;
  addedOn: string;
  reason: string;
  priority: WishPriority;
  url: string;
  note: string;
  excludeFromExpenses: boolean;
  /** Bought items only. */
  paidPrice: string;
  boughtOn: string;
};

export type WishField =
  | "name"
  | "price"
  | "expectedPrice"
  | "addedOn"
  | "reason"
  | "url"
  | "note"
  | "paidPrice"
  | "boughtOn";
export type WishErrors = Partial<Record<WishField, string>>;

export function emptyWishForm(today: string): WishForm {
  return {
    name: "",
    price: "",
    expectedPrice: "",
    addedOn: today,
    reason: "",
    priority: "medium",
    url: "",
    note: "",
    excludeFromExpenses: false,
    paidPrice: "",
    boughtOn: "",
  };
}

export function formFromItem(item: WishItem): WishForm {
  return {
    name: item.name,
    price: amountText(item.price),
    expectedPrice: item.expectedPrice === undefined ? "" : amountText(item.expectedPrice),
    addedOn: item.addedOn,
    reason: item.reason ?? "",
    priority: item.priority,
    url: item.url ?? "",
    note: item.note ?? "",
    excludeFromExpenses: item.excludeFromExpenses,
    paidPrice: item.paidPrice === undefined ? "" : amountText(item.paidPrice),
    boughtOn: item.status === "bought" ? (item.closedOn ?? "") : "",
  };
}

const URL_PATTERN = /^https?:\/\/\S+$/;

/** A non-negative amount ("0" allowed), `null` if malformed or negative. */
export function parseNonNegative(text: string): Cents | null {
  const value = parseBalanceInput(text);
  return value === null || value < 0 ? null : value;
}

/** Same rules as the contract and the domain; `bought` adds the purchase fields. */
export function validateWish(form: WishForm, today: string, bought = false): WishErrors {
  const errors: WishErrors = {};
  const name = form.name.trim();
  if (!name) errors.name = "Name fehlt.";
  else if (name.length > NAME_MAX) errors.name = `Höchstens ${NAME_MAX} Zeichen.`;
  if (parseAmountInput(form.price) === null) errors.price = "Preis über 0 €, z. B. 129,90.";
  if (form.expectedPrice.trim() && parseNonNegative(form.expectedPrice) === null) {
    errors.expectedPrice = "Betrag ab 0 €, z. B. 99 oder leer lassen.";
  }
  if (!form.addedOn) errors.addedOn = "Datum fehlt.";
  else if (form.addedOn > today) errors.addedOn = "Darf nicht in der Zukunft liegen.";
  if (form.reason.trim().length > REASON_MAX) errors.reason = `Höchstens ${REASON_MAX} Zeichen.`;
  const url = form.url.trim();
  if (url && (!URL_PATTERN.test(url) || url.length > URL_MAX)) {
    errors.url = "Ein Link mit http:// oder https://.";
  }
  if (form.note.trim().length > NOTE_MAX) errors.note = `Höchstens ${NOTE_MAX} Zeichen.`;
  if (bought) {
    if (parseNonNegative(form.paidPrice) === null) errors.paidPrice = "Betrag ab 0 €.";
    errors.boughtOn = closingDateError(form.boughtOn, form.addedOn, today);
    if (!errors.boughtOn) delete errors.boughtOn;
  }
  return errors;
}

/** The closing date of a buy or drop: set, not before the wish was added, not in the future. */
export function closingDateError(date: string, addedOn: string, today: string): string | undefined {
  if (!date) return "Datum fehlt.";
  if (date > today) return "Darf nicht in der Zukunft liegen.";
  if (date < addedOn) return "Liegt vor dem Tag, an dem der Wunsch dazukam.";
  return undefined;
}

const optional = (text: string) => text.trim() || undefined;

export function toInput(form: WishForm, bought = false): WishItemInput {
  return {
    name: form.name.trim(),
    price: parseAmountInput(form.price)!,
    expectedPrice: form.expectedPrice.trim() ? parseNonNegative(form.expectedPrice)! : undefined,
    addedOn: form.addedOn,
    reason: optional(form.reason),
    priority: form.priority,
    url: optional(form.url),
    note: optional(form.note),
    excludeFromExpenses: form.excludeFromExpenses,
    paidPrice: bought ? parseNonNegative(form.paidPrice)! : undefined,
    boughtOn: bought ? form.boughtOn : undefined,
  };
}

/** Server field errors (400) mapped onto the form fields. */
export function serverWishErrors(errors: Record<string, string>): WishErrors {
  const result: WishErrors = {};
  for (const [field, message] of Object.entries(errors)) {
    if (field in emptyWishForm("")) result[field as WishField] = message;
  }
  return result;
}

export type SettingsForm = { noticeDays: string; longDays: string; categoryId: string };
export type SettingsErrors = Partial<Record<"noticeDays" | "longDays", string>>;

function days(text: string): number | null {
  if (!/^\d{1,4}$/.test(text.trim())) return null;
  const value = Number(text.trim());
  return value >= 1 && value <= DAYS_MAX ? value : null;
}

export function validateSettings(form: SettingsForm): SettingsErrors {
  const errors: SettingsErrors = {};
  const notice = days(form.noticeDays);
  const long = days(form.longDays);
  if (notice === null) errors.noticeDays = `Ganze Tage von 1 bis ${DAYS_MAX}.`;
  if (long === null) errors.longDays = `Ganze Tage von 1 bis ${DAYS_MAX}.`;
  else if (notice !== null && long <= notice) errors.longDays = "Muss größer sein als „lange“.";
  return errors;
}

export function toSettings(form: SettingsForm): WishlistSettings {
  return {
    noticeDays: Number(form.noticeDays.trim()),
    longDays: Number(form.longDays.trim()),
    plannedCategoryId: form.categoryId ? Number(form.categoryId) : undefined,
  };
}
