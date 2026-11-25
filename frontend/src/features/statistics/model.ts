/**
 * Pure logic behind the statistics page (WP-44): kind in the URL, colors and signs of changes, folding small shares,
 * the trend picker and the chart scales. No React here, so it is unit-tested directly.
 */
import type { components } from "../../api/schema";
import type { CategoryTrees, CostType, Scope } from "../../api/types";
import { MINUS, formatDate } from "../../lib/format";
import { type Cents, cents, formatCents } from "../../lib/money";
import {
  COST_TYPE_LABEL,
  type CellRef,
  NO_SUBCATEGORY,
  REPORT_TITLE,
  type ReportKind,
} from "../reports/model";

type Schemas = components["schemas"];
export type YearStatistics = Schemas["YearStatistics"];
export type ComparisonValues = Schemas["ComparisonValues"];
export type ComparisonMain = Schemas["ComparisonMain"];
export type MainShare = Schemas["MainShare"];
export type TrendStatistics = Schemas["TrendStatistics"];
export type TrendMonth = Schemas["TrendMonth"];
export type TrendRange = Schemas["TrendRange"];
export type SavingsRateYear = Schemas["SavingsRateYear"];

// --- kind in the URL --------------------------------------------------------------------------------------------------

/** URL values of the kind (`?art=`), German like the paths; expenses are the default. */
export const KIND_PARAM: Record<ReportKind, string> = { expense: "ausgaben", income: "einnahmen" };

export function parseKind(value: string | null | undefined): ReportKind {
  return value === KIND_PARAM.income ? "income" : "expense";
}

// --- numbers ----------------------------------------------------------------------------------------------------------

const PERCENT = new Intl.NumberFormat("de-DE", {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
});

/** `23.2` → `23,2 %` (no-break space), `-0.4` → `−0,4 %`. */
export function formatPercent(value: number, plus = false): string {
  const text = `${PERCENT.format(Math.abs(value))} %`;
  if (value < 0) return MINUS + text;
  return (plus && value > 0 ? "+" : "") + text;
}

/** A change in percentage points: `+4,2 Pp.` */
export function formatPoints(value: number): string {
  const text = `${PERCENT.format(Math.abs(value))} Pp.`;
  if (value < 0) return MINUS + text;
  return (value > 0 ? "+" : "±") + text;
}

/** A signed amount change: `+392,35 €`, `−1.272,55 €`, `±0,00 €`. */
export function formatChange(value: Cents): string {
  const text = formatCents(cents(Math.abs(value)));
  if (value < 0) return MINUS + text;
  return (value > 0 ? "+" : "±") + text;
}

/**
 * The color of a change (WP-44): more expenses is bad (expense color), less is good (income color); for income the
 * other way round. Zero is neutral. The sign always comes with it, so color is never the only cue.
 */
export function changeTone(kind: ReportKind, change: number): "income" | "expense" | "neutral" {
  if (change === 0) return "neutral";
  const up = change > 0;
  if (kind === "expense") return up ? "expense" : "income";
  return up ? "income" : "expense";
}

/** The day and month of the cut-off: `2026-11-18` → `18.11.` */
export function dayMonth(iso: string): string {
  return formatDate(iso).slice(0, 6);
}

/** The column head and hint of the running year: `2026 bis 18.11.` */
export function yearLabel(stats: Pick<YearStatistics, "year" | "current" | "cutoff">): string {
  return stats.current ? `${stats.year} bis ${dayMonth(stats.cutoff)}` : String(stats.year);
}

// --- shares -----------------------------------------------------------------------------------------------------------

/** Shares below this percentage are folded into "Übrige (n)". */
export const SMALL_SHARE = 2;

/**
 * Splits the shares (largest first, as the API sends them) into the bars shown on their own and the small ones that
 * fold into "Übrige (n)".
 */
export function foldShares(shares: readonly MainShare[]): {
  shown: MainShare[];
  rest: MainShare[];
  restAmount: Cents;
  restPercent: number;
} {
  const small = shares.filter((share) => share.percent < SMALL_SHARE);
  if (small.length === 0) {
    return { shown: [...shares], rest: [], restAmount: cents(0), restPercent: 0 };
  }
  const restAmount = cents(small.reduce((sum, share) => sum + share.amount, 0));
  // Sum of the rounded shares, rounded again: what the bars next to it add up to
  const restPercent = Math.round(small.reduce((sum, share) => sum + share.percent, 0) * 10) / 10;
  return {
    shown: shares.filter((share) => share.percent >= SMALL_SHARE),
    rest: small,
    restAmount,
    restPercent,
  };
}

// --- comparison -------------------------------------------------------------------------------------------------------

export const COST_TYPE_SHORT: Record<CostType, string> = { fixed: "fix", variable: "variabel" };

/** True when a main category has subcategory rows to fold out ("(ohne Unterkategorie)" alone doesn't count). */
export function hasSubRows(main: ComparisonMain): boolean {
  return main.rows.some((row) => row.name !== undefined);
}

// --- trend ------------------------------------------------------------------------------------------------------------

export const TREND_RANGES: readonly { value: TrendRange; label: string }[] = [
  { value: "12m", label: "12 Monate" },
  { value: "5y", label: "5 Jahre" },
  { value: "all", label: "Alles" },
];

export type TrendOption = { value: string; label: string };
export type TrendGroup = { label: string; options: TrendOption[] };

/**
 * The trend picker: "Alle Ausgaben"/"Alle Einnahmen", then each main category with its subcategories ("↳ …").
 * Mains without subcategories need no group of their own.
 */
export function trendChoices(
  trees: CategoryTrees | undefined,
  kind: ReportKind,
): { all: TrendOption; groups: TrendGroup[]; singles: TrendOption[] } {
  const all = { value: "all", label: kind === "expense" ? "Alle Ausgaben" : "Alle Einnahmen" };
  const mains = trees?.[kind] ?? [];
  const label = (name: string, archived: boolean) => (archived ? `${name} (archiviert)` : name);
  const groups: TrendGroup[] = [];
  const singles: TrendOption[] = [];
  for (const main of mains) {
    const option = { value: String(main.id), label: label(main.name, main.archived) };
    if (main.subcategories.length === 0) {
      singles.push(option);
      continue;
    }
    groups.push({
      label: main.name,
      options: [
        option,
        ...main.subcategories.map((sub) => ({
          value: String(sub.id),
          label: `↳ ${label(sub.name, sub.archived || main.archived)}`,
        })),
      ],
    });
  }
  return { all, groups, singles };
}

/** The category a trend choice stands for, for the drill-down: the main, a subcategory row, or all. */
export function trendTarget(
  trees: CategoryTrees | undefined,
  kind: ReportKind,
  choice: string,
): { mainCategoryId?: number; categoryId?: number; label: string } {
  const all = kind === "expense" ? "Alle Ausgaben" : "Alle Einnahmen";
  if (choice === "all") return { label: all };
  const id = Number(choice);
  for (const main of trees?.[kind] ?? []) {
    if (main.id === id) return { mainCategoryId: id, label: main.name };
    const sub = main.subcategories.find((s) => s.id === id);
    if (sub) return { categoryId: id, label: `${main.name} › ${sub.name}` };
  }
  return { label: all };
}

/** The latest moving average (the last full month): "gleitender Ø heute". */
export function latestMovingAverage(months: readonly TrendMonth[]): Cents | undefined {
  for (let index = months.length - 1; index >= 0; index -= 1) {
    const value = months[index]!.movingAverage;
    if (value !== undefined) return cents(value);
  }
  return undefined;
}

// --- savings rate -----------------------------------------------------------------------------------------------------

/** Private: "Sparquote"; business: the same figure is the "Ergebnisquote". */
export function rateLabel(scope: Scope): string {
  return scope === "business" ? "Ergebnisquote" : "Sparquote";
}

// --- charts -----------------------------------------------------------------------------------------------------------

/** SVG polyline points of a series; `x` and `y` map index and value to the chart. */
export function polyline(
  values: readonly (number | undefined)[],
  x: (index: number) => number,
  y: (value: number) => number,
): string[] {
  // Gaps (undefined) split the line into segments
  const segments: string[] = [];
  let current: string[] = [];
  values.forEach((value, index) => {
    if (value === undefined) {
      if (current.length > 0) segments.push(current.join(" "));
      current = [];
      return;
    }
    current.push(`${x(index).toFixed(1)},${y(value).toFixed(1)}`);
  });
  if (current.length > 0) segments.push(current.join(" "));
  return segments;
}
export type ComparisonLine = {
  key: string;
  type: "main" | "sub" | "costType" | "total";
  label: string;
  values: ComparisonValues;
  /** The drill-down filter of the row (without period). */
  cell: Omit<CellRef, "label"> & { label: string };
  mainId?: number;
  open?: boolean;
  archived?: boolean;
  costType?: CostType;
};

/** Rows of the comparison: mains (by |Δ|, from the API) with their open subrows, cost types, the total last. */
export function comparisonRows(stats: YearStatistics, open: ReadonlySet<number>): ComparisonLine[] {
  const lines: ComparisonLine[] = [];
  const group = (main: ComparisonMain) => main.costType;
  for (const main of stats.comparison.mains) {
    const foldable = hasSubRows(main);
    const isOpen = foldable && open.has(main.id);
    lines.push({
      key: `m-${main.id}`,
      type: "main",
      label: main.name,
      values: main.values,
      cell: { mainCategoryId: main.id, label: main.name, group: group(main) },
      mainId: main.id,
      open: foldable ? isOpen : undefined,
      archived: main.archived,
      costType: main.costType,
    });
    if (!isOpen) continue;
    for (const row of main.rows) {
      const name = row.name ?? NO_SUBCATEGORY;
      lines.push({
        key: `r-${row.categoryId}`,
        type: "sub",
        label: name,
        values: row.values,
        cell: {
          categoryId: row.categoryId,
          label: `${main.name} › ${name}`,
          group: group(main),
        },
        archived: row.archived,
      });
    }
  }
  for (const costType of stats.comparison.costTypes) {
    lines.push({
      key: `c-${costType.costType}`,
      type: "costType",
      label: COST_TYPE_LABEL[costType.costType],
      values: costType.values,
      cell: {
        costType: costType.costType,
        label: COST_TYPE_LABEL[costType.costType],
        group: costType.costType,
      },
    });
  }
  lines.push({
    key: "total",
    type: "total",
    label: "Gesamt",
    values: stats.comparison.total,
    cell: { label: `Alle ${REPORT_TITLE[stats.kind]}` },
  });
  return lines;
}
