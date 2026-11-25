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
  parseYear,
  pickYear,
} from "./model";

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

/** The bookings behind one matrix cell, oldest first (FR-IE-4). */
export function useCellBookings(kind: ReportKind, year: number, scope: Scope, cell: CellRef) {
  const query = cellQuery(cell);
  return useQuery({
    queryKey: [...KEYS.reports, "cell", kind, year, scope, query],
    queryFn: () =>
      call<Booking[]>(() =>
        api.GET("/reports/{reportKind}/{year}/bookings", {
          params: { path: { reportKind: kind, year }, query: { scope, ...query } },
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
 * Year and scope of the report pages. They live in the URL (`?jahr=2025&bereich=geschaeftlich`) so a view can be
 * bookmarked; without them the last choice on this device is used, so switching between overview, expenses and
 * income keeps it. `year` is undefined until the years with data are known. `planned` is the "Wunschliste
 * einrechnen" toggle (WP-48), also in the URL.
 */
export function useReportParams() {
  const [params, setParams] = useSearchParams();
  const scope = parseScope(params.get("bereich")) ?? parseScope(readLocal(SCOPE_KEY)) ?? "private";
  const years = useReportYears(scope);
  const requested = parseYear(params.get("jahr")) ?? parseYear(readLocal(YEAR_KEY));
  const year = years.data ? pickYear(years.data, requested, new Date().getFullYear()) : undefined;
  const planned = params.get(PLANNED_PARAM) !== PLANNED_OFF;

  const update = (patch: { year?: number; scope?: Scope; planned?: boolean }) => {
    const next = new URLSearchParams(params);
    if (patch.scope) {
      next.set("bereich", SCOPE_PARAM[patch.scope]);
      writeLocal(SCOPE_KEY, SCOPE_PARAM[patch.scope]);
    }
    if (patch.year !== undefined) {
      next.set("jahr", String(patch.year));
      writeLocal(YEAR_KEY, String(patch.year));
    }
    if (patch.planned === true) next.delete(PLANNED_PARAM);
    if (patch.planned === false) next.set(PLANNED_PARAM, PLANNED_OFF);
    setParams(next, { replace: true });
  };

  /** The current choice as a query string for links between the report pages. */
  const search =
    year === undefined
      ? ""
      : `?jahr=${year}&bereich=${SCOPE_PARAM[scope]}${planned ? "" : `&${PLANNED_PARAM}=${PLANNED_OFF}`}`;

  return { scope, year, years, planned, update, search };
}

/** True where the planned wishlist line can appear, so the toggle is worth showing (WP-48). */
export function plannedApplies(kind: ReportKind, year: number, scope: Scope): boolean {
  return kind === "expense" && scope === "private" && year === new Date().getFullYear();
}
