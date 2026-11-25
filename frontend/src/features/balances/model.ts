/**
 * Pure logic behind the balance history page (WP-43): the range in the URL, the picker (the projection's plus closed
 * accounts), the summary figures. No React here, so it is unit-tested directly.
 */
import type { components } from "../../api/schema";
import type { Account, Scope } from "../../api/types";
import { type PickerGroup, pickerGroups, viewParam } from "../projection/model";

type Schemas = components["schemas"];
export type BalanceHistory = Schemas["BalanceHistory"];
export type BalanceHistoryMonth = Schemas["BalanceHistoryMonth"];
export type TrendRange = Schemas["TrendRange"];

export const RANGES: readonly { value: TrendRange; label: string }[] = [
  { value: "12m", label: "12 Monate" },
  { value: "5y", label: "5 Jahre" },
  { value: "all", label: "Alles" },
];

/** URL values (`?zeitraum=`), German like the paths. */
const RANGE_PARAM: Record<TrendRange, string> = { "12m": "12m", "5y": "5j", all: "alles" };

export function rangeParam(range: TrendRange): string {
  return RANGE_PARAM[range];
}

/** 12 Monate when missing or unknown. */
export function parseRange(value: string | null | undefined): TrendRange {
  return (Object.keys(RANGE_PARAM) as TrendRange[]).find((r) => RANGE_PARAM[r] === value) ?? "12m";
}

/** `2024-03-31` → `03/2024` */
function monthYear(iso: string): string {
  return `${iso.slice(5, 7)}/${iso.slice(0, 4)}`;
}

/**
 * The view picker: as on "Prognose" (sums, open accounts grouped by main account), plus the closed accounts of the
 * scope under "Geschlossen" (`Tagesgeld alt (bis 03/2024)`).
 */
export function balancePickerGroups(accounts: readonly Account[], scope: Scope): PickerGroup[] {
  const closed = accounts.filter((a) => a.closedOn && a.scope === scope);
  const groups = pickerGroups(accounts, scope);
  if (closed.length === 0) return groups;
  return [
    ...groups,
    {
      label: "Geschlossen",
      options: closed.map((a) => ({
        value: viewParam({ account: a.id }),
        label: `${a.name} (bis ${monthYear(a.closedOn!)})`,
      })),
    },
  ];
}

export type Extreme = { balance: number; month: BalanceHistoryMonth };

/** Summary: balance today (the last row), change over the range, highest and lowest month end (earliest on a tie). */
export function summary(history: BalanceHistory): {
  balance: number;
  change: number;
  highest: Extreme;
  lowest: Extreme;
} | null {
  const { months } = history;
  if (months.length === 0) return null;
  const last = months.at(-1)!;
  let highest = months[0]!;
  let lowest = months[0]!;
  for (const m of months) {
    if (m.endBalance > highest.endBalance) highest = m;
    if (m.endBalance < lowest.endBalance) lowest = m;
  }
  return {
    balance: last.endBalance,
    change: last.endBalance - (history.openingBalance ?? 0),
    highest: { balance: highest.endBalance, month: highest },
    lowest: { balance: lowest.endBalance, month: lowest },
  };
}

/** Newest month first, for the table. */
export function newestFirst(months: readonly BalanceHistoryMonth[]): BalanceHistoryMonth[] {
  return [...months].reverse();
}
