/**
 * Pure logic behind the standing-order screens (WP-40): labels, months, due dates for the create hint, the summary
 * shares, the create form's checks and the mapping of server messages onto fields. No React here, so it is unit-tested
 * directly. The overview itself is computed by the server (ADR-0009 §5); nothing here adds up plan items.
 */
import type {
  Account,
  AccountKind,
  AmountVersion,
  FinancingSummary,
  OccurrenceStatus,
  StandingOrderCreate,
  StandingOrderInterval,
  StandingOrderKind,
  StandingOrderOverview,
  StandingOrderSummary,
} from "../../api/types";
import { formatDate, monthName, monthShort } from "../../lib/format";
import { type Cents, cents, parseAmountInput } from "../../lib/money";

// --- labels ----------------------------------------------------------------------------------------------------------

export const KIND_OPTIONS: readonly { value: StandingOrderKind; label: string }[] = [
  { value: "income", label: "Einnahme" },
  { value: "expense", label: "Ausgabe" },
  { value: "transfer", label: "Umbuchung" },
];

export const INTERVALS: readonly StandingOrderInterval[] = [
  "monthly",
  "quarterly",
  "half_yearly",
  "yearly",
];

export const INTERVAL_LABEL: Record<StandingOrderInterval, string> = {
  monthly: "monatlich",
  quarterly: "vierteljährlich",
  half_yearly: "halbjährlich",
  yearly: "jährlich",
};

/** Short form for the "Zahlt daraus" list. */
const INTERVAL_SHORT: Record<StandingOrderInterval, string> = {
  monthly: "monatl.",
  quarterly: "vierteljährl.",
  half_yearly: "halbjährl.",
  yearly: "jährl.",
};

export const INTERVAL_MONTHS: Record<StandingOrderInterval, number> = {
  monthly: 1,
  quarterly: 3,
  half_yearly: 6,
  yearly: 12,
};

export const STATUS_LABEL: Record<OccurrenceStatus, string> = {
  planned: "geplant",
  booked: "gebucht",
  skipped: "Ausgesetzt",
  not_booked: "nicht gebucht",
};

/** `2026-11-01` → `01.11.` */
export function dayMonth(iso: string): string {
  return `${iso.slice(8, 10)}.${iso.slice(5, 7)}.`;
}

/** `2026-11-01` → `11.2026` (the "Seit" column) */
export function monthYear(iso: string): string {
  return `${iso.slice(5, 7)}.${iso.slice(0, 4)}`;
}

/** "monatlich am 01.", "jährlich am 01.11." — the day (and for yearly the month) comes from the anchor date. */
export function scheduleText(interval: StandingOrderInterval, anchorDate: string): string {
  const day = interval === "yearly" ? dayMonth(anchorDate) : `${anchorDate.slice(8, 10)}.`;
  return `${INTERVAL_LABEL[interval]} am ${day}`;
}

/** "Jan · ADAC" for a yearly item with a known next due date, else "vierteljährl. · Rundfunk". */
export function paidFromLabel(item: {
  name: string;
  interval: StandingOrderInterval;
  nextDueDate?: string;
}): string {
  const when =
    item.interval === "yearly" && item.nextDueDate
      ? monthShort(Number(item.nextDueDate.slice(5, 7)))
      : INTERVAL_SHORT[item.interval];
  return `${when} · ${item.name}`;
}

/** Occurrences per year of an interval: 12, 4, 2, 1. */
export function perYear(interval: StandingOrderInterval): number {
  return 12 / INTERVAL_MONTHS[interval];
}

// --- months ----------------------------------------------------------------------------------------------------------

export type YearMonth = { year: number; month: number };

/** `2026-11-25` → `{ year: 2026, month: 11 }` */
export function monthOf(iso: string): YearMonth {
  return { year: Number(iso.slice(0, 4)), month: Number(iso.slice(5, 7)) };
}

export function stepMonth({ year, month }: YearMonth, delta: number): YearMonth {
  const index = year * 12 + (month - 1) + delta;
  return { year: Math.floor(index / 12), month: (index % 12) + 1 };
}

/** `?monat=2026-11` ↔ `{ year: 2026, month: 11 }`; anything else is `undefined`. */
export function parseMonthParam(value: string | null): YearMonth | undefined {
  const match = /^(\d{4})-(\d{2})$/.exec(value ?? "");
  if (!match) return undefined;
  const year = Number(match[1]);
  const month = Number(match[2]);
  if (year < 1900 || month < 1 || month > 12) return undefined;
  return { year, month };
}

export function monthParam({ year, month }: YearMonth): string {
  return `${year}-${String(month).padStart(2, "0")}`;
}

export function monthTitle({ year, month }: YearMonth): string {
  return `${monthName(month)} ${year}`;
}

// --- due dates (display hints only; the server owns the schedule) ---------------------------------------------------

const pad = (n: number) => String(n).padStart(2, "0");
const lastDay = (year: number, month: number) => new Date(Date.UTC(year, month, 0)).getUTCDate();

/**
 * Due date `n` of an order: anchor + n × interval, always from the anchor; a day missing in that month becomes the
 * month's last day (ADR-0009 §2).
 */
export function dueDate(anchorDate: string, interval: StandingOrderInterval, n: number): string {
  const anchor = monthOf(anchorDate);
  const day = Number(anchorDate.slice(8, 10));
  const { year, month } = stepMonth(anchor, n * INTERVAL_MONTHS[interval]);
  return `${year}-${pad(month)}-${pad(Math.min(day, lastDay(year, month)))}`;
}

/** The first due date on or after `from` (and not after `endDate`), or `undefined` if there is none. */
export function firstDueOnOrAfter(
  anchorDate: string,
  interval: StandingOrderInterval,
  from: string,
  endDate?: string,
): string | undefined {
  const start = monthOf(anchorDate);
  const target = monthOf(from);
  const months = (target.year - start.year) * 12 + (target.month - start.month);
  // Start a little before the target month, then walk forward
  let n = Math.max(0, Math.floor(months / INTERVAL_MONTHS[interval]) - 1);
  let due = dueDate(anchorDate, interval, n);
  while (due < from) {
    n += 1;
    due = dueDate(anchorDate, interval, n);
  }
  return endDate && due > endDate ? undefined : due;
}

/**
 * Whether an order is due in `month` (the "Alle" list): `due` is that month's due date; otherwise `next` is the next one
 * after the month, and neither if the order has ended by then. Computed from anchor and interval, so a skipped
 * occurrence still counts as due.
 */
export function monthDue(
  order: { interval: StandingOrderInterval; anchorDate: string; endDate?: string },
  month: YearMonth,
): { due?: string; next?: string } {
  const first = `${monthParam(month)}-01`;
  const date = firstDueOnOrAfter(order.anchorDate, order.interval, first, order.endDate);
  if (!date) return {};
  return monthParam(monthOf(date)) === monthParam(month) ? { due: date } : { next: date };
}

// --- overview --------------------------------------------------------------------------------------------------------

export type Summary = {
  income: Cents;
  costs: Cents;
  transfers: Cents;
  left: Cents;
  /** Shares of the net income in percent (one decimal), absent without income. */
  shares?: { costs: number; transfers: number; left: number };
};

const share = (part: number, whole: number) => Math.round((part / whole) * 1000) / 10;

/** The summary card: the server's sums, plus each part's share of the net income for the meter and legend. */
export function summary(overview: StandingOrderOverview): Summary {
  const income = overview.income.total;
  const costs = overview.costs.total;
  const transfers = overview.transfers.total;
  return {
    income: cents(income),
    costs: cents(costs),
    transfers: cents(transfers),
    left: cents(overview.left),
    shares:
      income > 0
        ? {
            costs: share(costs, income),
            transfers: share(transfers, income),
            left: share(Math.max(0, overview.left), income),
          }
        : undefined,
  };
}

/** `47.5` → `47,5 %` */
export function formatShare(value: number): string {
  const text = value.toLocaleString("de-DE", { maximumFractionDigits: 1 });
  return text + " %";
}

export function isEmptyMonth(overview: StandingOrderOverview): boolean {
  return (
    overview.income.items.length === 0 &&
    overview.costs.items.length === 0 &&
    overview.transfers.items.length === 0
  );
}

/** Which action an occurrence offers: skip (planned or booked), undo (skipped), none (before `bookFrom`). */
export function occurrenceAction(status: OccurrenceStatus): "skip" | "undo" | undefined {
  if (status === "planned" || status === "booked") return "skip";
  if (status === "skipped") return "undo";
  return undefined;
}

// --- orders ----------------------------------------------------------------------------------------------------------

/** The accounts the overview is offered for: open top-level accounts (ADR-0009 §5). */
export function overviewAccounts(accounts: readonly Account[]): Account[] {
  return accounts.filter((account) => account.parentId === undefined && !account.closedOn);
}

/** One row of the "Alle" list: a standing order, or a financing's monthly installment (WP-42, `financingId` set). */
export type ListRow = StandingOrderSummary & { financingId?: number };

/** A financing as a monthly expense from its first to its last payment, with the installment valid today. */
export function financingRow(financing: FinancingSummary): ListRow {
  return {
    id: financing.id,
    financingId: financing.id,
    name: financing.name,
    kind: "expense",
    account: financing.account,
    category: financing.category,
    interval: "monthly",
    anchorDate: financing.firstDueDate,
    endDate: financing.payoffDate,
    ended: financing.paidOff,
    currentAmount: financing.installment,
    bookingError: financing.bookingError,
  };
}

/**
 * Standing orders and financings together, by name like the server's list. One-off payments (installment 0) aren't a
 * monthly cost and are left out.
 */
export function listRows(
  orders: readonly StandingOrderSummary[],
  financings: readonly FinancingSummary[],
): ListRow[] {
  return [...orders, ...financings.filter((f) => f.installment > 0).map(financingRow)].sort(
    (a, b) => a.name.localeCompare(b.name, "de", { sensitivity: "base" }),
  );
}

export type Total = { yearly: Cents; monthly: Cents };

/** Checking and cash accounts hold money to spend; savings and brokerage accounts don't. */
const SPENDING: ReadonlySet<AccountKind> = new Set(["checking", "cash"]);

/**
 * What a running order counts as in the totals of the "Alle" list:
 *
 * - `income`, `expenses`: as they are (a financing's installment is an expense).
 * - `transfers`: money moved from a spending account (checking, cash) to savings or brokerage; it is put aside, so it
 *   comes off what's left.
 * - `spending`: transfers between spending accounts (e.g. fun money to a second checking account); still money to
 *   spend, so it doesn't come off.
 * - `reserve`: transfers to the annual-costs reserve (WP-55); the yearly costs paid with that money are in the
 *   expenses already (proportionally), so taking the transfer off too would count them twice.
 * - `fromSavings`: transfers out of savings or brokerage; that money had left the spending accounts already.
 */
export type Bucket = "income" | "expenses" | "transfers" | "spending" | "reserve" | "fromSavings";

export const BUCKET_LABEL: Record<Bucket, string> = {
  income: "Einnahme",
  expenses: "Ausgabe",
  transfers: "Übertrag",
  spending: "zum Ausgeben",
  reserve: "jährl. Kosten",
  fromSavings: "zählt nicht",
};

/** What each bucket means, for the tooltip on the tag and the legend. */
export const BUCKET_HINT: Record<Bucket, string> = {
  income: "Wiederkehrende Einnahme. Kommt zu „Übrig“ dazu.",
  expenses:
    "Wiederkehrende Ausgabe oder Finanzierungsrate. Wird von „Übrig“ abgezogen; vierteljährliche und jährliche anteilig pro Monat.",
  transfers:
    "Übertrag von einem Giro- oder Bargeldkonto auf ein Spar- oder Depotkonto. Das Geld wird zurückgelegt und von „Übrig“ abgezogen.",
  spending:
    "Übertrag auf ein Giro- oder Bargeldkonto, z. B. Spaßgeld. Das Geld bleibt zum Ausgeben und wird nicht abgezogen.",
  reserve:
    "Übertrag auf das Konto für jährliche Kosten. Wird nicht abgezogen: Die jährlichen Kosten, die davon bezahlt werden, stecken schon anteilig in den Ausgaben.",
  fromSavings:
    "Übertrag von einem Spar- oder Depotkonto. Zählt nicht: Das Geld war schon zurückgelegt.",
};

type AccountInfo = Pick<Account, "id" | "kind" | "annualCostsReserve">;

/** The bucket of a running order, `undefined` for an ended one. An unknown account counts as a spending one. */
export function bucketOf(
  order: StandingOrderSummary,
  accounts: readonly AccountInfo[],
): Bucket | undefined {
  if (order.ended) return undefined;
  if (order.kind === "income") return "income";
  if (order.kind === "expense") return "expenses";
  const find = (id: number | undefined) => accounts.find((account) => account.id === id);
  const spends = (id: number | undefined) => {
    const kind = find(id)?.kind;
    return kind === undefined || SPENDING.has(kind);
  };
  if (!spends(order.account.id)) return "fromSavings";
  if (find(order.toAccount?.id)?.annualCostsReserve) return "reserve";
  return spends(order.toAccount?.id) ? "spending" : "transfers";
}

/** The order's amount per year: current amount × executions per year. */
export function yearlyAmount(order: StandingOrderSummary): Cents {
  return cents(order.currentAmount * perYear(order.interval));
}

/** The order's monthly share (per year ÷ 12, rounded to the cent); the totals add up exactly these. */
export function monthlyAmount(order: StandingOrderSummary): Cents {
  return cents(Math.round(yearlyAmount(order) / 12));
}

/**
 * Totals per bucket of the running orders and financings of every account (the "Alle" list), per year and as a
 * monthly average, plus what's left: income − expenses − transfers.
 */
export function orderTotals(
  orders: readonly StandingOrderSummary[],
  accounts: readonly AccountInfo[],
): Record<Bucket, Total> & { left: Total } {
  const sums = Object.fromEntries(
    (Object.keys(BUCKET_LABEL) as Bucket[]).map((bucket) => [bucket, { yearly: 0, monthly: 0 }]),
  ) as Record<Bucket, { yearly: number; monthly: number }>;
  for (const order of orders) {
    const bucket = bucketOf(order, accounts);
    if (!bucket) continue;
    sums[bucket].yearly += yearlyAmount(order);
    sums[bucket].monthly += monthlyAmount(order);
  }
  const totals = Object.fromEntries(
    Object.entries(sums).map(([bucket, sum]) => [
      bucket,
      { yearly: cents(sum.yearly), monthly: cents(sum.monthly) },
    ]),
  ) as Record<Bucket, Total>;
  const left = (key: keyof Total) =>
    cents(totals.income[key] - totals.expenses[key] - totals.transfers[key]);
  return { ...totals, left: { yearly: left("yearly"), monthly: left("monthly") } };
}

/** Running and ended orders of the "Alle" list. */
export function splitOrders<T extends { ended: boolean }>(
  orders: readonly T[],
): {
  active: T[];
  ended: T[];
} {
  return {
    active: orders.filter((order) => !order.ended),
    ended: orders.filter((order) => order.ended),
  };
}

export type OrderGroup = { kind: StandingOrderKind; title: string; rows: ListRow[] };

const GROUPS: readonly { kind: StandingOrderKind; title: string }[] = [
  { kind: "expense", title: "Ausgaben" },
  { kind: "income", title: "Einnahmen" },
  { kind: "transfer", title: "Überträge" },
];

/** The rows of the "Alle" list by kind, in their given order; kinds without rows are left out. */
export function groupOrders(rows: readonly ListRow[]): OrderGroup[] {
  return GROUPS.map((group) => ({
    ...group,
    rows: rows.filter((row) => row.kind === group.kind),
  })).filter((group) => group.rows.length > 0);
}

export type OrderSort = "name" | "name-ab" | "betrag-ab" | "betrag";

export const SORT_OPTIONS: readonly { value: OrderSort; label: string }[] = [
  { value: "name", label: "Name A–Z" },
  { value: "name-ab", label: "Name Z–A" },
  { value: "betrag-ab", label: "Höchster Betrag pro Monat" },
  { value: "betrag", label: "Niedrigster Betrag pro Monat" },
];

/** The sort order from the URL or the device; anything unknown is by name. */
export function parseSort(value: string | null): OrderSort {
  return SORT_OPTIONS.find((option) => option.value === value)?.value ?? "name";
}

/**
 * Sorted copy. Amounts compare by their monthly share, so a yearly payment ranks by what it costs per month; ties go
 * by name.
 */
export function sortOrders(rows: readonly ListRow[], sort: OrderSort): ListRow[] {
  const byName = (a: ListRow, b: ListRow) =>
    a.name.localeCompare(b.name, "de", { sensitivity: "base" });
  const sign = sort.endsWith("-ab") ? -1 : 1;
  if (sort === "name" || sort === "name-ab") return [...rows].sort((a, b) => sign * byName(a, b));
  return [...rows].sort((a, b) => sign * (monthlyAmount(a) - monthlyAmount(b)) || byName(a, b));
}

export type VersionTag = "aktuell" | "geplant" | undefined;

/**
 * Tags of the amount history: the version valid today is "aktuell" (before the start, the first one), later ones are
 * "geplant", earlier ones get none. `amounts` is oldest first, as the API sends them.
 */
export function versionTags(amounts: readonly AmountVersion[], today: string): VersionTag[] {
  let current = 0;
  amounts.forEach((version, index) => {
    if (version.validFrom <= today) current = index;
  });
  return amounts.map((_, index) =>
    index === current ? "aktuell" : index > current ? "geplant" : undefined,
  );
}

// --- create form -----------------------------------------------------------------------------------------------------

/** What the create form's fields hold: strings, exactly as typed or selected; IDs are "" when nothing is chosen. */
export type OrderForm = {
  kind: StandingOrderKind;
  name: string;
  accountId: string;
  toAccountId: string;
  categoryId: string;
  interval: StandingOrderInterval;
  anchorDate: string;
  amount: string;
  endDate: string;
  note: string;
};

export type OrderField =
  | "name"
  | "accountId"
  | "toAccountId"
  | "categoryId"
  | "interval"
  | "anchorDate"
  | "amount"
  | "endDate"
  | "note";
export type OrderErrors = Partial<Record<OrderField, string>>;

export const NAME_MAX = 60;
export const NOTE_MAX = 200;

export function emptyOrderForm(today: string, accountId = ""): OrderForm {
  return {
    kind: "expense",
    name: "",
    accountId,
    toAccountId: "",
    categoryId: "",
    interval: "monthly",
    anchorDate: today,
    amount: "",
    endDate: "",
    note: "",
  };
}

/** Switching the kind drops a category of the other tree and the target account when it's no longer a transfer. */
export function changeOrderKind(form: OrderForm, kind: StandingOrderKind): OrderForm {
  const sameTree = (form.kind === "income") === (kind === "income");
  return {
    ...form,
    kind,
    categoryId: sameTree && kind !== "transfer" ? form.categoryId : "",
    toAccountId: kind === "transfer" ? form.toAccountId : "",
  };
}

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

/** The same checks as the contract (StandingOrderCreate), in German. Returns the API body or the field errors. */
export function validateOrderForm(
  form: OrderForm,
): { input: StandingOrderCreate; errors?: undefined } | { input?: undefined; errors: OrderErrors } {
  const errors: OrderErrors = {};
  const name = form.name.trim();
  if (name === "") errors.name = "Bitte eine Bezeichnung eingeben.";
  else if (name.length > NAME_MAX) errors.name = `Höchstens ${NAME_MAX} Zeichen.`;
  const amount = parseAmountInput(form.amount);
  if (form.amount.trim() === "") errors.amount = "Betrag fehlt.";
  else if (amount === null) errors.amount = "Betrag ungültig, größer als 0, z. B. 42,90.";
  if (form.accountId === "") errors.accountId = "Konto fehlt.";
  if (form.kind === "transfer") {
    if (form.toAccountId === "") errors.toAccountId = "Zielkonto fehlt. Bitte ein Konto wählen.";
    else if (form.toAccountId === form.accountId)
      errors.toAccountId = "Zielkonto muss ein anderes Konto sein.";
  } else if (form.categoryId === "") {
    errors.categoryId = "Kategorie fehlt. Bitte eine wählen.";
  }
  if (!ISO_DATE.test(form.anchorDate)) errors.anchorDate = "Erste Ausführung fehlt.";
  if (form.endDate !== "") {
    if (!ISO_DATE.test(form.endDate)) errors.endDate = "Datum ungültig.";
    else if (ISO_DATE.test(form.anchorDate) && form.endDate < form.anchorDate)
      errors.endDate = "Die letzte Ausführung liegt vor der ersten.";
  }
  const note = form.note.trim();
  if (note.length > NOTE_MAX) errors.note = `Höchstens ${NOTE_MAX} Zeichen.`;
  if (Object.keys(errors).length > 0 || amount === null) return { errors };

  return {
    input: {
      name,
      kind: form.kind,
      accountId: Number(form.accountId),
      ...(form.kind === "transfer"
        ? { toAccountId: Number(form.toAccountId) }
        : { categoryId: Number(form.categoryId) }),
      interval: form.interval,
      anchorDate: form.anchorDate,
      amount,
      ...(form.endDate && { endDate: form.endDate }),
      ...(note && { note }),
    },
  };
}

/**
 * The `book_from` hint (ADR-0009 §4): due dates before today are never booked. `undefined` while the first execution
 * isn't in the past; otherwise the text with the next due date that will be booked (today counts), if any.
 */
export function pastAnchorHint(form: OrderForm, today: string): string | undefined {
  if (!ISO_DATE.test(form.anchorDate) || form.anchorDate >= today) return undefined;
  const end = ISO_DATE.test(form.endDate) ? form.endDate : undefined;
  const next = firstDueOnOrAfter(form.anchorDate, form.interval, today, end);
  return next
    ? `Ausführungen vor heute werden nicht gebucht. Die nächste am ${formatDate(next)} wird automatisch gebucht.`
    : "Ausführungen vor heute werden nicht gebucht. Es folgt keine weitere Ausführung.";
}

const FIELDS: readonly OrderField[] = [
  "name",
  "accountId",
  "toAccountId",
  "categoryId",
  "interval",
  "anchorDate",
  "amount",
  "endDate",
  "note",
];

/**
 * Puts a server answer onto a field where it clearly belongs: 400 field errors by name; ledger rule codes (category or
 * account); the order's own German messages by their subject. Everything else stays a form-level message.
 */
export function serverOrderErrors(
  code: string | undefined,
  message: string,
  fieldErrors: Record<string, string>,
  kind: StandingOrderKind,
): OrderErrors {
  const result: OrderErrors = {};
  for (const field of FIELDS) {
    if (fieldErrors[field]) result[field] = fieldErrors[field];
  }
  if (Object.keys(result).length > 0) return result;

  switch (code) {
    case "CATEGORY_NOT_FOUND":
    case "CATEGORY_KIND_MISMATCH":
    case "CATEGORY_ARCHIVED":
      return { categoryId: message };
    case "ACCOUNT_NOT_FOUND":
    case "BOOKING_AFTER_ACCOUNT_CLOSED":
    case "CLOSED_ACCOUNT_BALANCE_CHANGED":
      return kind === "transfer" && /Ziel/.test(message)
        ? { toAccountId: message }
        : { accountId: message };
    case "STANDING_ORDER_INVALID":
      if (/Name/.test(message)) return { name: message };
      if (/letzte Ausführung/.test(message)) return { endDate: message };
      if (/erste Ausführung/.test(message)) return { anchorDate: message };
      if (/Betrag/.test(message)) return { amount: message };
      if (/Notiz/.test(message)) return { note: message };
      if (/Konten|Zielkonto/.test(message)) return { toAccountId: message };
      if (/Kategorie/.test(message)) return { categoryId: message };
      return {};
    default:
      return {};
  }
}

// --- amount change ---------------------------------------------------------------------------------------------------

/** Checks an amount change: a valid-from date between start and end, an amount > 0. */
export function validateAmountChange(
  validFrom: string,
  amountText: string,
  anchorDate: string,
  endDate?: string,
):
  | { input: AmountVersion; errors?: undefined }
  | { input?: undefined; errors: { validFrom?: string; amount?: string } } {
  const errors: { validFrom?: string; amount?: string } = {};
  if (!ISO_DATE.test(validFrom)) errors.validFrom = "Datum fehlt.";
  else if (validFrom < anchorDate)
    errors.validFrom = `Frühestens ab der ersten Ausführung (${formatDate(anchorDate)}).`;
  else if (endDate && validFrom > endDate)
    errors.validFrom = `Spätestens bis zur letzten Ausführung (${formatDate(endDate)}).`;
  const amount = parseAmountInput(amountText);
  if (amountText.trim() === "") errors.amount = "Betrag fehlt.";
  else if (amount === null) errors.amount = "Betrag ungültig, größer als 0, z. B. 42,90.";
  if (Object.keys(errors).length > 0 || amount === null) return { errors };
  return { input: { validFrom, amount } };
}
