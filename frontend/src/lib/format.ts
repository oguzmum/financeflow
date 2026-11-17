/**
 * German display formatting (WP-17): dates, months and signed amounts. Amounts stay integer cents (ADR-0001);
 * the cents → euro step happens only in `formatCents`.
 */
import { type Cents, cents, formatCents } from "./money";

/** Typographic minus (U+2212), as in the design system: "−42,90 €", never a hyphen. */
export const MINUS = "−";

/** How a booking kind shows its amount (WP-17): sign and color always come together with a label. */
export type AmountKind = "income" | "expense" | "transfer" | "correction" | "neutral";

/**
 * Formats an amount with the sign its kind implies.
 *
 * - `income` / `expense`: the booking amount is positive (API convention); the sign comes from the kind:
 *   `+2.850,00 €` / `−42,90 €`. A negative value (e.g. a refund in a report) flips the sign.
 * - `transfer`: no sign, it moves money between own accounts.
 * - `correction`: signed by the value (`+` increase, `−` decrease of the balance).
 * - `neutral`: a signed value (balance, result): `−` when negative, `+` only with `plus`.
 */
export function formatAmount(value: Cents, kind: AmountKind = "neutral", plus = false): string {
  const magnitude = formatCents(cents(Math.abs(value)));
  switch (kind) {
    case "income":
      return (value < 0 ? MINUS : "+") + magnitude;
    case "expense":
      return (value < 0 ? "+" : MINUS) + magnitude;
    case "transfer":
      return magnitude;
    case "correction":
      return (value < 0 ? MINUS : "+") + magnitude;
    case "neutral":
      if (value < 0) return MINUS + magnitude;
      return (plus && value > 0 ? "+" : "") + magnitude;
  }
}

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

/** Parses an API date (`2026-11-15`) as a calendar day, without any time zone shift. */
function parseIsoDate(iso: string): Date {
  const match = ISO_DATE.exec(iso);
  if (!match) throw new RangeError(`not an ISO date: ${iso}`);
  const [, year, month, day] = match;
  return new Date(Date.UTC(Number(year), Number(month) - 1, Number(day)));
}

const DATE = new Intl.DateTimeFormat("de-DE", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  timeZone: "UTC",
});
const WEEKDAY = new Intl.DateTimeFormat("de-DE", { weekday: "short", timeZone: "UTC" });

/** `2026-11-15` → `15.11.2026` */
export function formatDate(iso: string): string {
  return DATE.format(parseIsoDate(iso));
}

/** `2026-11-15` → `So, 15.11.2026` (day group heading in booking lists) */
export function formatDayHeading(iso: string): string {
  const date = parseIsoDate(iso);
  return `${WEEKDAY.format(date).replace(".", "")}, ${DATE.format(date)}`;
}

const MONTHS = [
  "Januar",
  "Februar",
  "März",
  "April",
  "Mai",
  "Juni",
  "Juli",
  "August",
  "September",
  "Oktober",
  "November",
  "Dezember",
] as const;

// Chart axis labels from the design (three letters, no dot); Intl's short months ("Jan.", "Juni") don't match.
const MONTHS_SHORT = [
  "Jan",
  "Feb",
  "Mär",
  "Apr",
  "Mai",
  "Jun",
  "Jul",
  "Aug",
  "Sep",
  "Okt",
  "Nov",
  "Dez",
] as const;

function monthIndex(month: number): number {
  if (!Number.isInteger(month) || month < 1 || month > 12) {
    throw new RangeError(`month must be 1..12: ${month}`);
  }
  return month - 1;
}

/** `3` → `März` */
export function monthName(month: number): string {
  return MONTHS[monthIndex(month)]!;
}

/** `3` → `Mär` */
export function monthShort(month: number): string {
  return MONTHS_SHORT[monthIndex(month)]!;
}

/** Today as an API date (`YYYY-MM-DD`) in the browser's local time zone, e.g. as the capture default. */
export function todayIso(now: Date = new Date()): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/** `n` calendar days before an API date: `daysBefore("2026-03-01", 1)` → `"2026-02-28"`. */
export function daysBefore(iso: string, n: number): string {
  const date = parseIsoDate(iso);
  date.setUTCDate(date.getUTCDate() - n);
  return date.toISOString().slice(0, 10);
}

const DATE_TIME = new Intl.DateTimeFormat("de-DE", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
});

/** An API timestamp with offset (`2026-11-17T02:30:00+01:00`) in the browser's time zone: `17.11.2026, 02:30 Uhr` */
export function formatDateTime(iso: string): string {
  return `${DATE_TIME.format(new Date(iso))} Uhr`;
}
