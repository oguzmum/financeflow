/**
 * Pure logic behind the projection page (WP-41): the view in the URL, the account picker, labels and the chart scale.
 * No React here, so it is unit-tested directly.
 */
import type { components } from "../../api/schema";
import type { Account, Scope } from "../../api/types";
import { monthShort } from "../../lib/format";
import { axisTicks } from "../reports/model";

type Schemas = components["schemas"];
export type Projection = Schemas["Projection"];
export type ProjectionMonth = Schemas["ProjectionMonth"];
export type ProjectionGroup = Schemas["ProjectionGroup"];
export type ProjectionAccount = Schemas["ProjectionAccount"];
export type UnbookedOccurrence = Schemas["UnbookedOccurrence"];

// --- view in the URL --------------------------------------------------------------------------------------------------

/** What the page projects: a sum of accounts or one account. */
export type View = { group: ProjectionGroup } | { account: number };

export const GROUP_LABEL: Record<ProjectionGroup, string> = {
  total: "Gesamtvermögen",
  liquid: "Liquide",
  brokerage: "Depots",
};

/** URL values (`?ansicht=`), German like the paths: `gesamt`, `liquide`, `depots` or `konto-12`. */
const GROUP_PARAM: Record<ProjectionGroup, string> = {
  total: "gesamt",
  liquid: "liquide",
  brokerage: "depots",
};

export function viewParam(view: View): string {
  return "group" in view ? GROUP_PARAM[view.group] : `konto-${view.account}`;
}

/** Gesamtvermögen when the value is missing or unknown. */
export function parseView(value: string | null | undefined): View {
  const group = (Object.keys(GROUP_PARAM) as ProjectionGroup[]).find(
    (g) => GROUP_PARAM[g] === value,
  );
  if (group) return { group };
  const match = /^konto-(\d+)$/.exec(value ?? "");
  return match ? { account: Number(match[1]) } : { group: "total" };
}

export const HORIZONS = [
  { value: "6", label: "6 M" },
  { value: "12", label: "12 M" },
  { value: "24", label: "2 J" },
  { value: "60", label: "5 J" },
] as const;

export type Horizon = (typeof HORIZONS)[number]["value"];

/** 12 months when missing or not offered. */
export function parseHorizon(value: string | null | undefined): Horizon {
  return HORIZONS.find((h) => h.value === value)?.value ?? "12";
}

/** Summary label: `In 12 Monaten`, `In 2 Jahren`. */
export function horizonLabel(months: number): string {
  if (months % 12 === 0 && months > 12) return `In ${months / 12} Jahren`;
  return `In ${months} Monaten`;
}

// --- picker -----------------------------------------------------------------------------------------------------------

export type PickerGroup = { label: string; options: { value: string; label: string }[] };

/**
 * The view picker: the sums on top, then the open accounts of the scope, each main account with its sub-accounts
 * (`↳ Notgroschen`). Main accounts without sub-accounts are collected under "Weitere Konten".
 */
export function pickerGroups(accounts: readonly Account[], scope: Scope): PickerGroup[] {
  const open = accounts.filter((a) => !a.closedOn && a.scope === scope);
  const sums: PickerGroup = {
    label: "Summen",
    options: (Object.keys(GROUP_LABEL) as ProjectionGroup[]).map((group) => ({
      value: viewParam({ group }),
      label: GROUP_LABEL[group],
    })),
  };
  const mains = open.filter((a) => a.parentId === undefined);
  const withSubs: PickerGroup[] = [];
  const single: PickerGroup["options"] = [];
  for (const main of mains) {
    const subs = open.filter((a) => a.parentId === main.id);
    const option = { value: viewParam({ account: main.id }), label: main.name };
    if (subs.length === 0) {
      single.push(option);
    } else {
      withSubs.push({
        label: main.name,
        options: [
          option,
          ...subs.map((sub) => ({ value: viewParam({ account: sub.id }), label: `↳ ${sub.name}` })),
        ],
      });
    }
  }
  const rest = single.length > 0 ? [{ label: "Weitere Konten", options: single }] : [];
  return [sums, ...withSubs, ...rest];
}

// --- labels -----------------------------------------------------------------------------------------------------------

/** `Nov 2026` */
export function monthLabel(month: Pick<ProjectionMonth, "year" | "month">): string {
  return `${monthShort(month.month)} ${month.year}`;
}

/** `2026-11-19` → `19.11.` */
export function dayMonth(iso: string): string {
  return `${iso.slice(8, 10)}.${iso.slice(5, 7)}.`;
}

/** The basis of the variable spending: `Mai–Okt 2026`, `Dez 2025–Mai 2026`, `Okt 2026`. */
export function basisLabel(from: string, to: string): string {
  const fromYear = from.slice(0, 4);
  const toYear = to.slice(0, 4);
  const fromMonth = monthShort(Number(from.slice(5, 7)));
  const toMonth = monthShort(Number(to.slice(5, 7)));
  if (from.slice(0, 7) === to.slice(0, 7)) return `${toMonth} ${toYear}`;
  return fromYear === toYear
    ? `${fromMonth}–${toMonth} ${toYear}`
    : `${fromMonth} ${fromYear}–${toMonth} ${toYear}`;
}

/** Whether the projection has nothing planned: no standing orders and no future bookings (flat line). */
export function isFlat(projection: Projection): boolean {
  return projection.standingOrders === 0 && projection.futureBookings === 0;
}

/** The Liquide or Depots part of a sum, today or at the horizon end, from its accounts' own projections. */
export function partBalance(
  projection: Projection,
  part: "liquid" | "brokerage",
  at: "start" | "end",
): number {
  return projection.accounts
    .filter((a) => (a.kind === "brokerage") === (part === "brokerage"))
    .reduce((sum, a) => sum + (at === "start" ? a.startBalance : a.endBalance), 0);
}

// --- chart ------------------------------------------------------------------------------------------------------------

/**
 * Axis ticks for balances that may be negative: always include 0, a "nice" step from the reports' axis, the range
 * rounded out to whole steps.
 */
export function balanceTicks(values: readonly number[]): number[] {
  const lo = Math.min(0, ...values);
  const hi = Math.max(0, ...values);
  const step = axisTicks(hi - lo)[1]!;
  const first = Math.floor(lo / step) * step + 0; // + 0 turns -0 into 0
  const last = Math.max(Math.ceil(hi / step) * step, first + step);
  const ticks: number[] = [];
  for (let tick = first; tick <= last; tick += step) ticks.push(tick);
  return ticks;
}
