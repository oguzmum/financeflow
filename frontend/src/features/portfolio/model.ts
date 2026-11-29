/**
 * Pure logic behind the depot page (WP-49, ADR-0011): number formats for units, prices and gains, the default date of
 * a new valuation, the live sum of the valuation form and the "Alle Depots" figures. No React here.
 */
import type { components } from "../../api/schema";
import { MINUS } from "../../lib/format";

type Schemas = components["schemas"];
export type Portfolio = Schemas["Portfolio"];
export type PortfolioDepot = Schemas["PortfolioDepot"];
export type HoldingPosition = Schemas["HoldingPosition"];
export type HoldingPositionInput = Schemas["HoldingPositionInput"];
export type HoldingValuation = Schemas["HoldingValuation"];
export type HoldingValuationLine = Schemas["HoldingValuationLine"];
export type HoldingValuationInput = Schemas["HoldingValuationInput"];
export type HoldingValuationDraft = Schemas["HoldingValuationDraft"];
export type HoldingDraftLine = Schemas["HoldingDraftLine"];

/** URL value of the depot picker (`?depot=12`); absent = all depots. */
export const DEPOT_PARAM = "depot";

export const UNITS_MAX_DECIMALS = 6;

const UNITS = new Intl.NumberFormat("de-DE", { maximumFractionDigits: UNITS_MAX_DECIMALS });
const PRICE = new Intl.NumberFormat("de-DE", {
  minimumFractionDigits: 2,
  maximumFractionDigits: 4,
});

/** `12.5` → `12,5`, `1234.000001` → `1.234,000001`; a dash without units. */
export function formatUnits(units: number | undefined): string {
  return units === undefined ? "–" : UNITS.format(units);
}

/** Price per unit with up to 4 decimals: `98.7654` → `98,7654 €`; a dash without units. */
export function formatPrice(price: number | undefined): string {
  return price === undefined ? "–" : `${PRICE.format(price)}\u00a0€`;
}

/** `12.5` → `12,5` for an input field (no grouping). */
export function unitsInput(units: number | undefined): string {
  return units === undefined ? "" : String(units).replace(".", ",");
}

/**
 * Units typed in the form: empty is `undefined` (no units), `12,5` or `1.234,5` is a number, anything else (0, negative,
 * more than 6 decimals) is `null`.
 */
export function parseUnits(text: string): number | undefined | null {
  const trimmed = text.trim();
  if (trimmed === "") return undefined;
  const match = /^(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d+))?$/.exec(trimmed);
  if (!match) return null;
  const decimals = match[2] ?? "";
  if (decimals.length > UNITS_MAX_DECIMALS) return null;
  const value = Number(`${match[1]!.replaceAll(".", "")}.${decimals || "0"}`);
  return value > 0 ? value : null;
}

/** A share or change in ‰ as a signed percentage: `123` → `+12,3 %`, `-5` → `−0,5 %`, `0` → `±0,0 %`. */
export function formatSignedPermille(permille: number): string {
  const abs = Math.abs(permille);
  const sign = permille > 0 ? "+" : permille < 0 ? MINUS : "±";
  return `${sign}${Math.floor(abs / 10)},${abs % 10}\u00a0%`;
}

/** Share in ‰ without a sign: `423` → `42,3 %`. */
export function formatShare(permille: number): string {
  return `${Math.floor(permille / 10)},${permille % 10}\u00a0%`;
}

/** Color class of a gain or change: + income color, − negative color, 0 plain. */
export function gainClass(value: number): string | undefined {
  if (value > 0) return "ff-amount--income";
  if (value < 0) return "app-prj-negative";
  return undefined;
}

/** Gain in ‰ of the booked balance, rounded half up as on the server; undefined if the booked balance is ≤ 0. */
export function gainPermille(gain: number, booked: number): number | undefined {
  if (booked <= 0) return undefined;
  const raw = (gain * 1000) / booked;
  return raw < 0 ? -Math.round(-raw) : Math.round(raw);
}

/** Last day of the month before `today` (ISO). */
export function lastMonthEnd(today: string): string {
  const year = Number(today.slice(0, 4));
  const month = Number(today.slice(5, 7));
  const end = new Date(Date.UTC(year, month - 1, 0));
  return end.toISOString().slice(0, 10);
}

/** Default date of a new valuation: the last month end if it has none yet, else today. */
export function defaultValuationDate(today: string, taken: readonly string[]): string {
  const end = lastMonthEnd(today);
  return taken.includes(end) ? today : end;
}

/** Figures for "Alle Depots": the sums of the depots and the newest valuation date among them. */
export function combine(depots: readonly PortfolioDepot[]): {
  marketValue: number;
  bookedBalance: number;
  gain: number;
  gainPermille?: number;
  asOf?: string;
  valuated: boolean;
} {
  let marketValue = 0;
  let bookedBalance = 0;
  let asOf: string | undefined;
  for (const depot of depots) {
    marketValue += depot.marketValue;
    bookedBalance += depot.bookedBalance;
    if (depot.asOf && (!asOf || depot.asOf > asOf)) asOf = depot.asOf;
  }
  const gain = marketValue - bookedBalance;
  return {
    marketValue,
    bookedBalance,
    gain,
    gainPermille: gainPermille(gain, bookedBalance),
    asOf,
    valuated: depots.some((d) => d.basis === "valuation"),
  };
}

/** Sum of the entered line values plus cash; lines without a valid value count as 0. */
export function formTotal(values: readonly (number | null | undefined)[], cash: number): number {
  return values.reduce<number>((sum, value) => sum + (value ?? 0), cash);
}
