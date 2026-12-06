import { useQuery } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { Booking, Scope } from "../../api/types";
import { readLocal, writeLocal } from "../../lib/storage";
import {
  type CellRef,
  type ReportKind,
  SCOPE_PARAM,
  type YearReport,
  cellQuery,
  parseScope,
  pickYear,
} from "./model";
import {
  type Period,
  type PeriodReport,
  type PeriodStatistics,
  parseChoice,
  periodSearch,
  resolvePeriod,
  storedChoice,
} from "./period";

export function useReportYears(scope: Scope) {
  return useQuery({
    queryKey: [...KEYS.reports, "years", scope],
    queryFn: () =>
      call<number[]>(() => api.GET("/reports/years", { params: { query: { scope } } })),
  });
}

/**
 * One year report. `includePlanned` (default on) adds the planned wishlist line where it applies (WP-48: expenses,
 * current year, private); off, every value is a sum of bookings.
 */
export function useYearReport(
  kind: ReportKind,
  year: number | undefined,
  scope: Scope,
  includePlanned = true,
) {
  return useQuery({
    queryKey: [...KEYS.reports, "year", kind, year, scope, includePlanned],
    enabled: year !== undefined,
    queryFn: () =>
      call<YearReport>(() =>
        api.GET("/reports/{reportKind}/{year}", {
          params: {
            path: { reportKind: kind, year: year! },
            query: { scope, includePlanned: includePlanned ? undefined : false },
          },
        }),
      ),
  });
}

/** The bookings behind one matrix cell, oldest first (FR-IE-4); a period cell (WP-54) asks the period endpoint. */
export function useCellBookings(kind: ReportKind, year: number, scope: Scope, cell: CellRef) {
  const period = cell.period;
  const query = cellQuery(cell);
  return useQuery({
    queryKey: [...KEYS.reports, "cell", kind, year, scope, query, period, cell.year],
    queryFn: () =>
      period
        ? call<Booking[]>(() =>
            api.GET("/reports/{reportKind}/period/bookings", {
              params: {
                path: { reportKind: kind },
                query: {
                  scope,
                  from: period.from,
                  to: period.to,
                  year: cell.year,
                  costType: cell.costType,
                  mainCategoryId: cell.mainCategoryId,
                  categoryId: cell.categoryId,
                },
              },
            }),
          )
        : call<Booking[]>(() =>
            api.GET("/reports/{reportKind}/{year}/bookings", {
              params: { path: { reportKind: kind, year }, query: { scope, ...query } },
            }),
          ),
  });
}

/** Category × year of a period (WP-54). */
export function usePeriodReport(kind: ReportKind, period: Period | undefined, scope: Scope) {
  return useQuery({
    queryKey: [...KEYS.reports, "period", kind, period?.from, period?.to, scope],
    enabled: period !== undefined,
    queryFn: () =>
      call<PeriodReport>(() =>
        api.GET("/reports/{reportKind}/period", {
          params: {
            path: { reportKind: kind },
            query: { scope, from: period!.from, to: period!.to },
          },
        }),
      ),
  });
}

/** Sums, Ø, year totals and shares of a period (WP-54); under the reports key like the other statistics. */
export function usePeriodStatistics(period: Period | undefined, scope: Scope) {
  return useQuery({
    queryKey: [...KEYS.reports, "statistics", "period", period?.from, period?.to, scope],
    enabled: period !== undefined,
    queryFn: () =>
      call<PeriodStatistics>(() =>
        api.GET("/statistics/period", {
          params: { query: { scope, from: period!.from, to: period!.to } },
        }),
      ),
  });
}

const SCOPE_KEY = "ff.reports.scope";
const YEAR_KEY = "ff.reports.year";

/** URL switch of the planned wishlist line (WP-48): on by default, `?wunschliste=aus` turns it off. */
export const PLANNED_PARAM = "wunschliste";
const PLANNED_OFF = "aus";

/**
 * Year (or period, WP-54) and scope of the report pages. They live in the URL (`?jahr=2025&bereich=geschaeftlich`,
 * `?zeitraum=gesamt`, `?von=2020&bis=2024`) so a view can be bookmarked; without them the last choice on this device
 * is used, so switching between overview, expenses, income and statistics keeps it. `year` is undefined until the
 * years with data are known; `period` is set instead of a year when "Gesamt" or a range is chosen. `planned` is the
 * "Wunschliste einrechnen" toggle (WP-48), also in the URL.
 */
export function useReportParams() {
  const [params, setParams] = useSearchParams();
  const scope = parseScope(params.get("bereich")) ?? parseScope(readLocal(SCOPE_KEY)) ?? "private";
  const years = useReportYears(scope);
  const choice = parseChoice(params, readLocal(YEAR_KEY));
  const current = new Date().getFullYear();
  const requested = choice.type === "year" ? choice.year : undefined;
  const year = years.data ? pickYear(years.data, requested, current) : undefined;
  const period = years.data ? resolvePeriod(choice, years.data, current) : undefined;
  const planned = params.get(PLANNED_PARAM) !== PLANNED_OFF;

  const update = (patch: {
    year?: number;
    scope?: Scope;
    planned?: boolean;
    /** "Gesamt" or a from–to range of whole years. */
    period?: "all" | { from: number; to: number };
  }) => {
    const next = new URLSearchParams(params);
    if (patch.scope) {
      next.set("bereich", SCOPE_PARAM[patch.scope]);
      writeLocal(SCOPE_KEY, SCOPE_PARAM[patch.scope]);
    }
    if (patch.year !== undefined) {
      for (const name of PERIOD_PARAMS) next.delete(name);
      next.set("jahr", String(patch.year));
      writeLocal(YEAR_KEY, String(patch.year));
    }
    if (patch.period !== undefined) {
      for (const name of PERIOD_PARAMS) next.delete(name);
      if (patch.period === "all") {
        next.set("zeitraum", "gesamt");
        writeLocal(YEAR_KEY, storedChoice({ type: "all" }));
      } else {
        const from = Math.min(patch.period.from, patch.period.to);
        const to = Math.max(patch.period.from, patch.period.to);
        next.set("von", String(from));
        next.set("bis", String(to));
        writeLocal(YEAR_KEY, storedChoice({ type: "range", from, to }));
      }
    }
    if (patch.planned === true) next.delete(PLANNED_PARAM);
    if (patch.planned === false) next.set(PLANNED_PARAM, PLANNED_OFF);
    setParams(next, { replace: true });
  };

  /** The current choice as a query string for links between the report pages. */
  const search = period
    ? `?${periodSearch(period)}&bereich=${SCOPE_PARAM[scope]}`
    : year === undefined
      ? ""
      : `?jahr=${year}&bereich=${SCOPE_PARAM[scope]}${planned ? "" : `&${PLANNED_PARAM}=${PLANNED_OFF}`}`;

  return { scope, year, period, years, planned, update, search };
}

/** Every URL parameter of the year or period choice. */
const PERIOD_PARAMS = ["jahr", "zeitraum", "von", "bis"] as const;

/** True where the planned wishlist line can appear, so the toggle is worth showing (WP-48). */
export function plannedApplies(kind: ReportKind, year: number, scope: Scope): boolean {
  return kind === "expense" && scope === "private" && year === new Date().getFullYear();
}
