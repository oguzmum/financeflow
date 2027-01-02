/**
 * Pure logic behind the overview and the income/expenses views (WP-31): year and scope choice, the matrix lines of a
 * `YearReport`, the drill-down filter of a cell, month results and the chart scale. No React here, so it is unit-tested
 * directly.
 */
import type { components } from "../../api/schema";
import type { CostType, Scope } from "../../api/types";
import { MINUS } from "../../lib/format";
import { type Cents, cents } from "../../lib/money";

type Schemas = components["schemas"];
export type YearReport = Schemas["YearReport"];
export type ReportKind = Schemas["ReportKind"];
export type Amounts = Schemas["Amounts"];
export type ReportPlanned = Schemas["ReportPlanned"];

export const REPORT_TITLE: Record<ReportKind, string> = {
  expense: "Ausgaben",
  income: "Einnahmen",
};

export const COST_TYPE_LABEL: Record<CostType, string> = {
  fixed: "Fixkosten",
  variable: "Variable Ausgaben",
};

export const COST_TYPE_COLOR: Record<CostType, string> = {
  fixed: "var(--fixed)",
  variable: "var(--variable)",
};

/** Label of the row that holds bookings on a main category itself. */
export const NO_SUBCATEGORY = "(ohne Unterkategorie)";

/** Label of the planned wishlist row (WP-48); the API sends the same name. */
export const PLANNED_LABEL = "Wunschliste (geplant)";

/** Legend under every view that marks values including the planned wishlist line. */
export const PLANNED_LEGEND = "inkl. geplanter Wunschliste";

// --- year and scope ---------------------------------------------------------------------------------------------------

/** URL values of the scope (`?bereich=`): German, like the paths. */
export const SCOPE_PARAM: Record<Scope, string> = { private: "privat", business: "geschaeftlich" };

export function parseScope(value: string | null | undefined): Scope | undefined {
  if (value === SCOPE_PARAM.private) return "private";
  if (value === SCOPE_PARAM.business) return "business";
  return undefined;
}

export function parseYear(value: string | null | undefined): number | undefined {
  if (!value || !/^\d{4}$/.test(value)) return undefined;
  return Number(value);
}

/**
 * The year to show: the requested one if it has data or is the current year, else the current year if it has data, else the newest year with
 * data (`years` is newest first, FR-IE-3). Without any data it is the current year (the API returns zeros).
 */
export function pickYear(years: readonly number[], requested: number | undefined, current: number) {
  if (requested !== undefined && (requested === current || years.includes(requested)))
    return requested;
  if (years.includes(current)) return current;
  return years[0] ?? current;
}

/** The year select's options, newest first: every year with data, the current year and the shown one. */
export function yearOptions(years: readonly number[], shown: number, current: number): number[] {
  return [...new Set([...years, shown, current])].sort((a, b) => b - a);
}

// --- matrix -----------------------------------------------------------------------------------------------------------

/**
 * What a cell of the matrix stands for, as the filters of `GET /reports/{kind}/{year}/bookings`: at most one of
 * `costType`, `mainCategoryId`, `categoryId`; no month = the year column. `label` and `context` name it in the
 * drill-down.
 */
export type CellRef = {
  month?: number;
  costType?: CostType;
  mainCategoryId?: number;
  categoryId?: number;
  /** Row label, e.g. "Lebensmittel › Supermarkt" or "Fixkosten". */
  label: string;
  /** The cost type group the row belongs to (expenses only), for the context line. */
  group?: CostType;
  /** Only bookings up to this day (a statistics value of the running year, WP-44). */
  until?: string;
  /** The planned wishlist row (WP-48): its drill-down lists the counted wishes instead of bookings. */
  planned?: boolean;
  /** A value of a period (WP-54): the bookings of these years up to today; `year` narrows to one of them. */
  period?: { from: number; to: number };
  /** With `period`: one year of it, absent for the whole period. */
  year?: number;
};

export type LineType = "group" | "main" | "sub" | "planned" | "total";

export type MatrixLine = {
  key: string;
  type: LineType;
  label: string;
  amounts: Amounts;
  /** The row part of the drill-down filter; the month is added per cell. */
  cell: CellRef;
  archived?: boolean;
  /** Main rows only: `true`/`false` when it has subcategory rows to fold, absent when there is nothing to fold. */
  open?: boolean;
  costType?: CostType;
  /** The month (1–12) whose value, like the year value, includes the planned wishlist line (WP-48). */
  plannedMonth?: number;
};

/**
 * True when a main category has rows to show below it. A main whose only row is "(ohne Unterkategorie)" shows that
 * sum in its own row already.
 */
export function hasSubRows(main: YearReport["groups"][number]["mains"][number]): boolean {
  return main.rows.some((row) => row.name !== undefined);
}

function subLabel(row: { name?: string; planned?: boolean }): string {
  if (row.planned) return PLANNED_LABEL;
  return row.name ?? NO_SUBCATEGORY;
}

/**
 * True when the value of a cell includes the planned wishlist line: the planned row itself, its main category, its
 * cost type and the total, in the planned month and the year column (WP-48).
 */
export function includesPlanned(
  planned: ReportPlanned | undefined,
  cell: Pick<CellRef, "month" | "costType" | "mainCategoryId" | "categoryId" | "planned">,
): boolean {
  if (!planned) return false;
  if (cell.month !== undefined && cell.month !== planned.month) return false;
  if (cell.planned) return true;
  if (cell.categoryId !== undefined) return false;
  if (cell.mainCategoryId !== undefined) return cell.mainCategoryId === planned.mainCategoryId;
  if (cell.costType !== undefined) return cell.costType === planned.costType;
  return true;
}

/**
 * The matrix rows in display order (WP-18): for expenses a cost-type row, then its mains, each followed by its rows
 * unless folded; the total last. Income has a single group without cost type, which gets no row of its own (it would
 * repeat the total).
 */
export function matrixLines(report: YearReport, collapsed: ReadonlySet<number>): MatrixLine[] {
  const lines: MatrixLine[] = [];
  const planned = report.planned;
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
        plannedMonth: planned && planned.costType === costType ? planned.month : undefined,
      });
    }
    for (const main of group.mains) {
      const foldable = hasSubRows(main);
      const open = foldable && !collapsed.has(main.id);
      lines.push({
        key: `m-${main.id}`,
        type: "main",
        label: main.name,
        amounts: main.subtotal,
        cell: { mainCategoryId: main.id, label: main.name, group: costType },
        archived: main.archived,
        open: foldable ? open : undefined,
        costType,
        plannedMonth: planned && planned.mainCategoryId === main.id ? planned.month : undefined,
      });
      if (!open) continue;
      for (const row of main.rows) {
        lines.push({
          key: row.planned ? `p-${row.categoryId}` : `r-${row.categoryId}`,
          type: row.planned ? "planned" : "sub",
          label: subLabel(row),
          amounts: row.amounts,
          cell: {
            categoryId: row.categoryId,
            label: row.planned ? PLANNED_LABEL : `${main.name} › ${subLabel(row)}`,
            group: costType,
            planned: row.planned || undefined,
          },
          archived: row.archived,
          costType,
          plannedMonth: row.planned ? planned?.month : undefined,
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
    plannedMonth: planned?.month,
  });
  return lines;
}

/** IDs of every main category that can be folded, for "Alle zuklappen". */
export function foldableMains(report: YearReport): number[] {
  return report.groups.flatMap((group) => group.mains.filter(hasSubRows).map((main) => main.id));
}

/** The query of the drill-down request for a cell of a year. */
export function cellQuery(cell: CellRef) {
  return {
    month: cell.month,
    costType: cell.costType,
    mainCategoryId: cell.mainCategoryId,
    categoryId: cell.categoryId,
    until: cell.until,
  };
}

/** Stable key of a cell (selection highlight, query key). */
export function cellKey(cell: CellRef | undefined): string {
  if (!cell) return "";
  const key = [
    cell.month ?? "y",
    cell.costType ?? "",
    cell.mainCategoryId ?? "",
    cell.categoryId ?? "",
    ...(cell.until ? [cell.until] : []),
    ...(cell.period ? [`${cell.period.from}-${cell.period.to}`, cell.year ?? "all"] : []),
  ].join(":");
  // The planned row shares its category ID with the category's own row
  return cell.planned ? `p:${key}` : key;
}

/** The value of a period: a month (1–12) or the year. */
export function valueIn(amounts: Amounts, period: number | "year"): Cents {
  return cents(period === "year" ? amounts.year : (amounts.months[period - 1] ?? 0));
}

const PLAIN = new Intl.NumberFormat("de-DE", {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

/** Matrix cell text: euros without the currency sign ("Beträge in €"), "–" for zero. A refund surplus shows "−". */
export function formatMatrix(value: number): string {
  if (value === 0) return "–";
  const text = PLAIN.format(Math.abs(value) / 100);
  return value < 0 ? MINUS + text : text;
}

// --- overview ---------------------------------------------------------------------------------------------------------

/** `planned`: the part of `expense` that is the planned wishlist line (WP-48), 0 in other months. */
export type MonthResult = {
  month: number;
  income: Cents;
  expense: Cents;
  result: Cents;
  planned: Cents;
};

/** Income, expenses and result per month (FR-IE-1/2 monthly totals, FR-ACC-6 for the business scope). */
export function monthResults(income: YearReport, expense: YearReport): MonthResult[] {
  return Array.from({ length: 12 }, (_, index) => {
    const inc = income.total.months[index] ?? 0;
    const exp = expense.total.months[index] ?? 0;
    const planned = expense.planned?.month === index + 1 ? expense.planned.amount : 0;
    return {
      month: index + 1,
      income: cents(inc),
      expense: cents(exp),
      result: cents(inc - exp),
      planned: cents(planned),
    };
  });
}

/** Fixed and variable expenses of a period, from the cost-type subtotals. */
export function costTypeSplit(
  report: YearReport,
  period: number | "year" = "year",
): Record<CostType, Cents> {
  const split = { fixed: cents(0), variable: cents(0) };
  for (const group of report.groups) {
    if (group.costType) split[group.costType] = valueIn(group.subtotal, period);
  }
  return split;
}

/** Share of a part in percent, rounded; 0 when the whole is not positive. */
export function percent(part: number, whole: number): number {
  return whole > 0 ? Math.round((part / whole) * 100) : 0;
}

/**
 * The month a phone shows first: the current month in the current year; otherwise the last month with data, or
 * December for a past year without any.
 */
export function initialMonth(report: YearReport, today: Date): number {
  if (report.year === today.getFullYear()) return today.getMonth() + 1;
  for (let index = 11; index >= 0; index -= 1) {
    if ((report.total.months[index] ?? 0) !== 0) return index + 1;
  }
  return 12;
}

/** The main categories with a value in a period, in report order, with the period value of each row. */
export function periodMains(report: YearReport, period: number | "year") {
  return report.groups.map((group) => ({
    costType: group.costType,
    total: valueIn(group.subtotal, period),
    mains: group.mains
      .map((main) => ({
        main,
        value: valueIn(main.subtotal, period),
        rows: main.rows
          .map((row) => ({ row, label: subLabel(row), value: valueIn(row.amounts, period) }))
          .filter((entry) => entry.value !== 0),
      }))
      .filter((entry) => entry.value !== 0),
  }));
}

/** The biggest main category of the year and the rest (income cards). */
export function biggestMain(
  report: YearReport,
): { name: string; value: Cents; rest: Cents } | undefined {
  const mains = report.groups.flatMap((group) => group.mains);
  const top = mains.reduce<(typeof mains)[number] | undefined>(
    (best, main) => (!best || main.subtotal.year > best.subtotal.year ? main : best),
    undefined,
  );
  if (!top || top.subtotal.year <= 0) return undefined;
  return {
    name: top.name,
    value: cents(top.subtotal.year),
    rest: cents(report.total.year - top.subtotal.year),
  };
}

// --- chart ------------------------------------------------------------------------------------------------------------

/**
 * A "nice" axis for a maximum in cents: 4 equal steps of 1, 1.5, 2, 2.5, 3, 4, 5, 6 or 8 × 10^n euros that reach the maximum.
 * Returns the tick values in cents, starting at 0.
 */
export function axisTicks(maxCents: number, steps = 4): number[] {
  const maxEuros = Math.max(maxCents, 0) / 100;
  if (maxEuros <= 0) return Array.from({ length: steps + 1 }, (_, i) => i * 25_000);
  const raw = maxEuros / steps;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step =
    [1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10].map((f) => f * magnitude).find((s) => s >= raw) ?? raw;
  return Array.from({ length: steps + 1 }, (_, i) => Math.round(i * step * 100));
}

const AXIS = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 0 });

/** Axis label in whole euros: `300000` → `3.000`. */
export function formatAxis(valueCents: number): string {
  return AXIS.format(valueCents / 100);
}
