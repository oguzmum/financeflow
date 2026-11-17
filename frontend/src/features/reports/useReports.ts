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

export function useYearReport(kind: ReportKind, year: number | undefined, scope: Scope) {
  return useQuery({
    queryKey: [...KEYS.reports, "year", kind, year, scope],
    enabled: year !== undefined,
    queryFn: () =>
      call<YearReport>(() =>
        api.GET("/reports/{reportKind}/{year}", {
          params: { path: { reportKind: kind, year: year! }, query: { scope } },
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

/**
 * Year and scope of the report pages. They live in the URL (`?jahr=2025&bereich=geschaeftlich`) so a view can be
 * bookmarked; without them the last choice on this device is used, so switching between overview, expenses and
 * income keeps it. `year` is undefined until the years with data are known.
 */
export function useReportParams() {
  const [params, setParams] = useSearchParams();
  const scope = parseScope(params.get("bereich")) ?? parseScope(readLocal(SCOPE_KEY)) ?? "private";
  const years = useReportYears(scope);
  const requested = parseYear(params.get("jahr")) ?? parseYear(readLocal(YEAR_KEY));
  const year = years.data ? pickYear(years.data, requested, new Date().getFullYear()) : undefined;

  const update = (patch: { year?: number; scope?: Scope }) => {
    const next = new URLSearchParams(params);
    if (patch.scope) {
      next.set("bereich", SCOPE_PARAM[patch.scope]);
      writeLocal(SCOPE_KEY, SCOPE_PARAM[patch.scope]);
    }
    if (patch.year !== undefined) {
      next.set("jahr", String(patch.year));
      writeLocal(YEAR_KEY, String(patch.year));
    }
    setParams(next, { replace: true });
  };

  /** The current choice as a query string for links between the report pages. */
  const search = year === undefined ? "" : `?jahr=${year}&bereich=${SCOPE_PARAM[scope]}`;

  return { scope, year, years, update, search };
}
