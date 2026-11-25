/**
 * Savings plan (WP-46): pure helpers for percentages in ‰, the URL state of the calculator and chart colors. Amounts
 * stay integer cents (ADR-0001); the backend splits the rate and computes the compound interest.
 */
import { MINUS } from "../../lib/format";
import { type Cents, cents, formatCents } from "../../lib/money";

export const TOTAL_PERMILLE = 1000;
export const MAX_RATES = 4;
export const DEFAULT_RETURN_PERMILLE = 70;
export const MIN_RETURN_PERMILLE = -100;
export const MAX_RETURN_PERMILLE = 200;

/** `125` → `12,5 %`, `-100` → `−10,0 %` (no-break space before %). */
export function formatPermille(permille: number): string {
  const sign = permille < 0 ? MINUS : "";
  const abs = Math.abs(permille);
  return `${sign}${Math.floor(abs / 10)},${abs % 10}\u00a0%`;
}

/** `125` → `12,5` for an input field. */
export function permilleInput(permille: number): string {
  return formatPermille(permille).replace(/\u00a0%$/, "");
}

const PERCENT_INPUT = /^([-−]?)(\d{1,3})(?:[,.](\d))?$/;

/**
 * Parses a typed-in percentage with at most one decimal (`"12,5"`, `"7"`, `"-3,5"`, optionally with `%`) into ‰.
 * `null` if malformed or outside `min`…`max` (in ‰).
 */
export function parsePermille(text: string, min = 0, max = TOTAL_PERMILLE): number | null {
  const match = PERCENT_INPUT.exec(text.trim().replace(/\s*%$/, ""));
  if (!match) return null;
  const value = Number(match[2]) * 10 + Number(match[3] ?? "0");
  const permille = match[1] && value > 0 ? -value : value;
  return permille < min || permille > max ? null : permille;
}

/** What the sum footer says: `null` at exactly 100,0 %. */
export function sumProblem(sum: number): string | null {
  if (sum === TOTAL_PERMILLE) return null;
  return sum < TOTAL_PERMILLE
    ? `noch ${formatPermille(TOTAL_PERMILLE - sum)} offen`
    : `${formatPermille(sum - TOTAL_PERMILLE)} zu viel`;
}

/** Whole euros without decimals (`50000` → `500 €`), anything else with cents. */
export function formatRate(value: Cents): string {
  return value % 100 === 0
    ? `${new Intl.NumberFormat("de-DE").format(value / 100)}\u00a0€`
    : formatCents(value);
}

/** Cents as an amount input value without the currency: `50000` → `500,00`. */
export function centsInput(value: number): string {
  return new Intl.NumberFormat("de-DE", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(value / 100);
}

// --- URL state ---------------------------------------------------------------------------------------------------

/** Query parameters of the page; German like the report pages (`?jahr=…`). Amounts in cents. */
export const PARAM = {
  rate: "sparrate",
  start: "start",
  return: "rendite",
  rates: "raten",
} as const;

/** A non-negative integer of cents from the URL, else `null`. */
export function parseCentsParam(value: string | null): Cents | null {
  if (value === null || !/^\d{1,15}$/.test(value)) return null;
  return cents(Number(value));
}

export function parseReturnParam(value: string | null): number | null {
  if (value === null || !/^-?\d{1,3}$/.test(value)) return null;
  const permille = Number(value);
  return permille < MIN_RETURN_PERMILLE || permille > MAX_RETURN_PERMILLE ? null : permille;
}

/** `"50000,75000"` → two rates; `null` if absent, malformed, empty or more than four. */
export function parseRatesParam(value: string | null): Cents[] | null {
  if (value === null) return null;
  const parts = value.split(",");
  if (parts.length === 0 || parts.length > MAX_RATES) return null;
  const rates = parts.map(parseCentsParam);
  return rates.every((rate) => rate !== null) ? (rates as Cents[]) : null;
}

// --- colors ------------------------------------------------------------------------------------------------------

/** ETF segments: the accent in steps towards the surface (as in the screen design). */
const ETF_COLORS = [
  "var(--accent)",
  "color-mix(in srgb, var(--accent) 60%, var(--surface))",
  "color-mix(in srgb, var(--accent) 30%, var(--surface))",
  "var(--transfer)",
  "color-mix(in srgb, var(--transfer) 55%, var(--surface))",
  "color-mix(in srgb, var(--transfer) 25%, var(--surface))",
];

export function etfColor(index: number): string {
  return ETF_COLORS[index % ETF_COLORS.length]!;
}

/** One line per compared rate; the third is dashed in the chart. */
const RATE_COLORS = ["var(--accent)", "var(--expense)", "var(--ink-muted)", "var(--income)"];

export function rateColor(index: number): string {
  return RATE_COLORS[index % RATE_COLORS.length]!;
}

/** Chart axis label: `150000000` → `1,5 Mio.`, `25000000` → `250.000`. */
export function formatAxisShort(valueCents: number): string {
  const euros = valueCents / 100;
  if (Math.abs(euros) >= 1_000_000) {
    return `${new Intl.NumberFormat("de-DE", { maximumFractionDigits: 2 }).format(euros / 1_000_000)} Mio.`;
  }
  return new Intl.NumberFormat("de-DE", { maximumFractionDigits: 0 }).format(euros);
}
