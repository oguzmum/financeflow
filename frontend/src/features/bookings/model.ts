/**
 * Pure logic behind capture, edit and the booking list (WP-37): form state ↔ API input, validation, pickers,
 * most-used categories, periods and day groups. No React here, so all of it is unit-tested directly.
 */
import type {
  Account,
  Booking,
  BookingInput,
  BookingKind,
  Category,
  CategoryKind,
  CategoryTrees,
} from "../../api/types";
import { cents, formatCents, parseAmountInput } from "../../lib/money";

// --- form state ------------------------------------------------------------------------------------------------------

/** What the form fields hold: strings, exactly as typed or selected. IDs are "" when nothing is chosen. */
export type BookingForm = {
  kind: BookingKind;
  amount: string;
  accountId: string;
  toAccountId: string;
  categoryId: string;
  direction: "increase" | "decrease";
  date: string;
  note: string;
  description: string;
};

export type FormField = "amount" | "accountId" | "toAccountId" | "categoryId" | "date";
export type FormErrors = Partial<Record<FormField, string>>;

export function emptyForm(date: string, accountId = ""): BookingForm {
  return {
    kind: "expense",
    amount: "",
    accountId,
    toAccountId: "",
    categoryId: "",
    direction: "decrease",
    date,
    note: "",
    description: "",
  };
}

/** `614` → `"6,14"` for the amount field (no thousands dots, so it parses back unchanged). */
export function amountText(value: number): string {
  return formatCents(cents(value)).replace(/\s*€$/, "").replaceAll(".", "");
}

export function formFromBooking(booking: Booking): BookingForm {
  return {
    kind: booking.kind,
    amount: amountText(booking.amount),
    accountId: String(booking.account.id),
    toAccountId: booking.toAccount ? String(booking.toAccount.id) : "",
    categoryId: booking.category ? String(booking.category.id) : "",
    direction: booking.direction ?? "decrease",
    date: booking.date,
    note: booking.note ?? "",
    description: booking.description ?? "",
  };
}

/**
 * Switching the kind keeps amount, account, date and texts. The category is dropped when it belongs to the other tree
 * (an expense category can't be an income category), the target account when it's no longer a transfer.
 */
export function changeKind(form: BookingForm, kind: BookingKind): BookingForm {
  const sameTree = (form.kind === "income") === (kind === "income");
  return {
    ...form,
    kind,
    categoryId: sameTree && kind !== "transfer" ? form.categoryId : "",
    toAccountId: kind === "transfer" ? form.toAccountId : "",
  };
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** Checks the form before it is sent. Returns the API input, or the German field errors. */
export function validateForm(
  form: BookingForm,
): { input: BookingInput; errors?: undefined } | { input?: undefined; errors: FormErrors } {
  const errors: FormErrors = {};
  const amount = parseAmountInput(form.amount);
  if (form.amount.trim() === "") errors.amount = "Betrag fehlt.";
  else if (amount === null) errors.amount = "Betrag ungültig, z. B. 42,90.";
  if (form.accountId === "") errors.accountId = "Konto fehlt.";
  if (!ISO_DATE.test(form.date)) errors.date = "Datum fehlt.";
  if ((form.kind === "income" || form.kind === "expense") && form.categoryId === "") {
    errors.categoryId = "Kategorie fehlt. Bitte eine wählen.";
  }
  if (form.kind === "transfer") {
    if (form.toAccountId === "") errors.toAccountId = "Zielkonto fehlt. Bitte ein Konto wählen.";
    else if (form.toAccountId === form.accountId)
      errors.toAccountId = "Zielkonto muss ein anderes Konto sein.";
  }
  if (Object.keys(errors).length > 0 || amount === null) return { errors };

  const note = form.note.trim();
  const description = form.description.trim();
  return {
    input: {
      kind: form.kind,
      date: form.date,
      amount,
      accountId: Number(form.accountId),
      ...(form.kind === "transfer" && { toAccountId: Number(form.toAccountId) }),
      ...((form.kind === "income" || form.kind === "expense") && {
        categoryId: Number(form.categoryId),
      }),
      ...(form.kind === "correction" && { direction: form.direction }),
      ...(note && { note }),
      ...(description && { description }),
    },
  };
}

/** Maps the server's field errors (400 `errors[]`) onto form fields; unknown fields are left out. */
export function serverFieldErrors(errors: Record<string, string>): FormErrors {
  const result: FormErrors = {};
  for (const field of ["amount", "accountId", "toAccountId", "categoryId", "date"] as const) {
    if (errors[field]) result[field] = errors[field];
  }
  return result;
}

// --- pickers ---------------------------------------------------------------------------------------------------------

export type Option = { value: string; label: string };

/**
 * Accounts for a picker, top-level first with their sub-accounts as "Parent › Sub" (API order). Closed accounts are
 * hidden (FR-ACC-0), except `keepId` (editing an old booking still shows its account) or with `includeClosed`
 * (filters may look at old accounts).
 */
export function accountOptions(
  accounts: readonly Account[],
  { keepId, includeClosed = false }: { keepId?: string; includeClosed?: boolean } = {},
): Option[] {
  const names = new Map(accounts.map((account) => [account.id, account.name]));
  return accounts
    .filter((account) => includeClosed || !account.closedOn || String(account.id) === keepId)
    .map((account) => {
      const parent = account.parentId === undefined ? undefined : names.get(account.parentId);
      const name = parent ? `${parent} › ${account.name}` : account.name;
      return {
        value: String(account.id),
        label: account.closedOn ? `${name} (geschlossen)` : name,
      };
    });
}

export type OptionGroup = { label: string; options: Option[] };

export function treeFor(trees: CategoryTrees, kind: BookingKind): Category[] {
  return kind === "income" ? trees.income : kind === "expense" ? trees.expense : [];
}

/**
 * Category picker for a kind: one group per main category, the main category itself first, then "Main › Sub".
 * Archived categories are hidden except `keepId` (editing keeps a booking's archived category visible).
 */
export function categoryOptions(
  trees: CategoryTrees,
  kind: BookingKind,
  keepId?: string,
): OptionGroup[] {
  const visible = (category: Category) => !category.archived || String(category.id) === keepId;
  const label = (name: string, category: Category) =>
    category.archived ? `${name} (archiviert)` : name;
  return treeFor(trees, kind)
    .map((main) => ({
      label: main.name,
      options: [main, ...main.subcategories].filter(visible).map((category) => ({
        value: String(category.id),
        label: label(category === main ? main.name : `${main.name} › ${category.name}`, category),
      })),
    }))
    .filter((group) => group.options.length > 0);
}

export type CategoryInfo = {
  id: number;
  main: string;
  sub?: string;
  kind: CategoryKind;
  costType?: "fixed" | "variable";
  archived: boolean;
};

/** Every category by ID, with its main category's name and cost type (subcategories inherit it). */
export function categoryIndex(trees: CategoryTrees): Map<number, CategoryInfo> {
  const index = new Map<number, CategoryInfo>();
  for (const main of [...trees.income, ...trees.expense]) {
    const base = { main: main.name, kind: main.kind, costType: main.costType };
    index.set(main.id, { ...base, id: main.id, archived: main.archived });
    for (const sub of main.subcategories) {
      index.set(sub.id, { ...base, id: sub.id, sub: sub.name, archived: sub.archived });
    }
  }
  return index;
}

/**
 * The most-used categories in `bookings` (capture chips, WP-18), most bookings first, ties by most recent use.
 * Archived and unknown categories are skipped.
 */
export function topCategories(
  bookings: readonly Booking[],
  index: Map<number, CategoryInfo>,
  limit: number,
): CategoryInfo[] {
  const stats = new Map<number, { count: number; last: string }>();
  for (const booking of bookings) {
    if (!booking.category) continue;
    const entry = stats.get(booking.category.id) ?? { count: 0, last: "" };
    entry.count += 1;
    if (booking.date > entry.last) entry.last = booking.date;
    stats.set(booking.category.id, entry);
  }
  return [...stats.entries()]
    .sort(([, a], [, b]) => b.count - a.count || b.last.localeCompare(a.last))
    .map(([id]) => index.get(id))
    .filter((info): info is CategoryInfo => info !== undefined && !info.archived)
    .slice(0, limit);
}

// --- list ------------------------------------------------------------------------------------------------------------

export type PeriodKey = "all" | "thisMonth" | "lastMonth" | "thisYear" | "lastYear";

export const PERIODS: readonly { value: PeriodKey; label: string }[] = [
  { value: "all", label: "Alle" },
  { value: "thisMonth", label: "Dieser Monat" },
  { value: "lastMonth", label: "Letzter Monat" },
  { value: "thisYear", label: "Dieses Jahr" },
  { value: "lastYear", label: "Letztes Jahr" },
];

const pad = (n: number) => String(n).padStart(2, "0");
const iso = (year: number, month: number, day: number) => `${year}-${pad(month)}-${pad(day)}`;
const lastDay = (year: number, month: number) => new Date(Date.UTC(year, month, 0)).getUTCDate();

/** `from`/`to` (inclusive) for a period, relative to `today` (`YYYY-MM-DD`). */
export function periodRange(period: PeriodKey, today: string): { from?: string; to?: string } {
  const year = Number(today.slice(0, 4));
  const month = Number(today.slice(5, 7));
  switch (period) {
    case "all":
      return {};
    case "thisMonth":
      return { from: iso(year, month, 1), to: iso(year, month, lastDay(year, month)) };
    case "lastMonth": {
      const y = month === 1 ? year - 1 : year;
      const m = month === 1 ? 12 : month - 1;
      return { from: iso(y, m, 1), to: iso(y, m, lastDay(y, m)) };
    }
    case "thisYear":
      return { from: iso(year, 1, 1), to: iso(year, 12, 31) };
    case "lastYear":
      return { from: iso(year - 1, 1, 1), to: iso(year - 1, 12, 31) };
  }
}

/** Consecutive bookings of the same date, in list order (the API sends newest first). */
export function groupByDay(bookings: readonly Booking[]): { date: string; items: Booking[] }[] {
  const groups: { date: string; items: Booking[] }[] = [];
  for (const booking of bookings) {
    const last = groups.at(-1);
    if (last?.date === booking.date) last.items.push(booking);
    else groups.push({ date: booking.date, items: [booking] });
  }
  return groups;
}

/**
 * The value to hand to `<Amount kind={booking.kind}>`: the positive booking amount (the kind adds the sign), except a
 * decreasing correction, which is negative so it shows "−".
 */
export function displayValue(booking: Booking): number {
  return booking.kind === "correction" && booking.direction === "decrease"
    ? -booking.amount
    : booking.amount;
}

/** Category text of a list row: "Main › Sub", the accounts for transfers, "Saldokorrektur" for corrections. */
export function rowTitle(booking: Booking): string {
  if (booking.category) {
    return booking.category.subcategory
      ? `${booking.category.main} › ${booking.category.subcategory}`
      : booking.category.main;
  }
  return booking.kind === "transfer" ? "Umbuchung" : "Saldokorrektur";
}

/** Account text of a list row: "Girokonto", or "Girokonto → Notgroschen" for transfers. */
export function rowAccounts(booking: Booking): string {
  return booking.toAccount
    ? `${booking.account.name} → ${booking.toAccount.name}`
    : booking.account.name;
}
