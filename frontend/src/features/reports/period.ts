/**
 * Periods of whole years (WP-54): "Gesamt" (first year with data until the current year) or "Zeitraum" (from–to). The
 * choice, its URL form and the lines of a `PeriodReport`. No React here.
 */
import type { components } from "../../api/schema";
import type { CostType } from "../../api/types";
import { type Cents, cents } from "../../lib/money";
import {
  COST_TYPE_LABEL,
  type CellRef,
  NO_SUBCATEGORY,
  REPORT_TITLE,
  type ReportKind,
  parseYear,
} from "./model";

type Schemas = components["schemas"];
export type PeriodReport = Schemas["PeriodReport"];
export type YearAmounts = Schemas["YearAmounts"];
export type PeriodStatistics = Schemas["PeriodStatistics"];

/** A resolved period; `all` marks "Gesamt". */
export type Period = { from: number; to: number; all: boolean };

/** What the user picked: one year, "Gesamt" or a from–to range. */
export type PeriodChoice =
  { type: "year"; year?: number } | { type: "all" } | { type: "range"; from: number; to: number };

/** URL value of `?zeitraum=` and the stored choice for "Gesamt". */
export const ALL_PARAM = "gesamt";

/** The choice from the URL (`?jahr=`, `?zeitraum=gesamt`, `?von=&bis=`), else from the stored one. */
export function parseChoice(
  params: { get: (name: string) => string | null },
  stored: string | null | undefined,
): PeriodChoice {
  const year = parseYear(params.get("jahr"));
  if (year !== undefined) return { type: "year", year };
  if (params.get("zeitraum") === ALL_PARAM) return { type: "all" };
  const from = parseYear(params.get("von"));
  const to = parseYear(params.get("bis"));
  if (from !== undefined && to !== undefined) return range(from, to);
  return parseStored(stored);
}

/** The stored choice: `2025`, `gesamt` or `2020-2024`. */
export function parseStored(stored: string | null | undefined): PeriodChoice {
  if (stored === ALL_PARAM) return { type: "all" };
  const match = stored?.match(/^(\d{4})-(\d{4})$/);
  if (match) return range(Number(match[1]), Number(match[2]));
  return { type: "year", year: parseYear(stored) };
}

export function storedChoice(choice: Exclude<PeriodChoice, { type: "year" }>): string {
  return choice.type === "all" ? ALL_PARAM : `${choice.from}-${choice.to}`;
}

function range(a: number, b: number): PeriodChoice {
  return { type: "range", from: Math.min(a, b), to: Math.max(a, b) };
}

/**
 * The period of a choice: "Gesamt" runs from the first year with data (not after the current year) to the current
 * year. Undefined for a single year.
 */
export function resolvePeriod(
  choice: PeriodChoice,
  years: readonly number[],
  current: number,
): Period | undefined {
  if (choice.type === "year") return undefined;
  if (choice.type === "range") return { from: choice.from, to: choice.to, all: false };
  const past = years.filter((year) => year <= current);
  return { from: past.length > 0 ? Math.min(...past) : current, to: current, all: true };
}

/** "Gesamt 2019–2026", "2020–2024" or "2024". */
export function periodLabel(period: Period): string {
  const span = period.from === period.to ? String(period.from) : `${period.from}–${period.to}`;
  return period.all ? `Gesamt ${span}` : span;
}

/** The years of a period, oldest first. */
export function periodYears(period: Pick<Period, "from" | "to">): number[] {
  return Array.from({ length: period.to - period.from + 1 }, (_, i) => period.from + i);
}

/** The query of a link to the same period (the scope is added by the caller). */
export function periodSearch(period: Period): string {
  return period.all ? `zeitraum=${ALL_PARAM}` : `von=${period.from}&bis=${period.to}`;
}

// --- lines ------------------------------------------------------------------------------------------------------------

export type PeriodLine = {
  key: string;
  type: "group" | "main" | "sub" | "total";
  label: string;
  amounts: YearAmounts;
  /** The row part of the drill-down filter, without the period. */
  cell: CellRef;
  archived?: boolean;
  /** Main rows only: `true`/`false` when it has subcategory rows to fold, absent when there is nothing to fold. */
  open?: boolean;
  costType?: CostType;
};

/**
 * The rows of a period report in the order of the year matrix: cost-type row, its mains, each with its rows unless
 * folded; the total last. `open` lists the unfolded mains (folded by default).
 */
export function periodLines(report: PeriodReport, open: ReadonlySet<number>): PeriodLine[] {
  const lines: PeriodLine[] = [];
  for (const group of report.groups) {
    const costType = group.costType;
    if (costType) {
      lines.push({
        key: `g-${costType}`,
        type: "group",
        label: COST_TYPE_LABEL[costType],
        amounts: group.subtotal,
        cell: { costType, label: COST_TYPE_LABEL[costType], group: costType },
        costType,
      });
    }
    for (const main of group.mains) {
      const foldable = main.rows.some((row) => row.name !== undefined);
      const isOpen = foldable && open.has(main.id);
      lines.push({
        key: `m-${main.id}`,
        type: "main",
        label: main.name,
        amounts: main.subtotal,
        cell: { mainCategoryId: main.id, label: main.name, group: costType },
        archived: main.archived,
        open: foldable ? isOpen : undefined,
        costType,
      });
      if (!isOpen) continue;
      for (const row of main.rows) {
        const label = row.name ?? NO_SUBCATEGORY;
        lines.push({
          key: `r-${row.categoryId}`,
          type: "sub",
          label,
          amounts: row.amounts,
          cell: { categoryId: row.categoryId, label: `${main.name} › ${label}`, group: costType },
          archived: row.archived,
          costType,
        });
      }
    }
  }
  const title = REPORT_TITLE[report.kind];
  lines.push({
    key: "total",
    type: "total",
    label: `Summe ${title}`,
    amounts: report.total,
    cell: { label: `Alle ${title}` },
  });
  return lines;
}

/** IDs of every main category that can be unfolded. */
export function foldablePeriodMains(report: PeriodReport): number[] {
  return report.groups.flatMap((group) =>
    group.mains.filter((main) => main.rows.some((row) => row.name !== undefined)).map((m) => m.id),
  );
}

/** The drill-down cell of a line in the whole period or in one of its years. */
export function periodCell(line: Pick<PeriodLine, "cell">, period: Period, year?: number): CellRef {
  return { ...line.cell, period: { from: period.from, to: period.to }, year };
}

/** Fixed and variable expenses of the period, from the cost-type subtotals. */
export function periodCostTypes(report: PeriodReport): Record<CostType, Cents> {
  const split = { fixed: cents(0), variable: cents(0) };
  for (const group of report.groups) {
    if (group.costType) split[group.costType] = cents(group.subtotal.sum);
  }
  return split;
}

/** True when the kind has no value at all in the period. */
export function isEmpty(report: PeriodReport): boolean {
  return report.total.sum === 0 && report.total.years.every((value) => value === 0);
}

export type YearResult = {
  year: number;
  income: Cents;
  expense: Cents;
  result: Cents;
  current: boolean;
};

/** Income, expenses and result per year of the period statistics, oldest first. */
export function yearResults(stats: PeriodStatistics): YearResult[] {
  return stats.years.map((y) => ({
    year: y.year,
    income: cents(y.income),
    expense: cents(y.expense),
    result: cents(y.result),
    current: y.current,
  }));
}

/** The Ø basis as the UI says it. */
export function monthBasis(months: number): string {
  if (months === 0) return "noch kein voller Monat";
  return months === 1 ? "aus 1 vollen Monat" : `aus ${months} vollen Monaten`;
}

/** Kind-specific title for a period, e.g. "Ausgaben Gesamt 2019–2026". */
export function periodTitle(kind: ReportKind, period: Period): string {
  return `${REPORT_TITLE[kind]} ${periodLabel(period)}`;
}

/** The biggest main category of the period and the rest (income cards). */
export function biggestPeriodMain(
  report: PeriodReport,
): { name: string; value: Cents; rest: Cents } | undefined {
  const mains = report.groups.flatMap((group) => group.mains);
  const top = mains.reduce<(typeof mains)[number] | undefined>(
    (best, main) => (!best || main.subtotal.sum > best.subtotal.sum ? main : best),
    undefined,
  );
  if (!top || top.subtotal.sum <= 0) return undefined;
  return {
    name: top.name,
    value: cents(top.subtotal.sum),
    rest: cents(report.total.sum - top.subtotal.sum),
  };
}
