import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { Scope } from "../../api/types";
import type { ReportKind } from "../reports/model";
import type { SavingsRateYear, TrendRange, TrendStatistics, YearStatistics } from "./model";

// Under the reports key: a booking change invalidates the statistics too

export function useYearStatistics(kind: ReportKind, scope: Scope, year: number | undefined) {
  return useQuery({
    queryKey: [...KEYS.reports, "statistics", "year", kind, scope, year],
    enabled: year !== undefined,
    queryFn: () =>
      call<YearStatistics>(() =>
        api.GET("/statistics/year", { params: { query: { kind, scope, year: year! } } }),
      ),
  });
}

export function useTrend(kind: ReportKind, scope: Scope, category: string, range: TrendRange) {
  return useQuery({
    queryKey: [...KEYS.reports, "statistics", "trend", kind, scope, category, range],
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<TrendStatistics>(() =>
        api.GET("/statistics/trend", { params: { query: { kind, scope, category, range } } }),
      ),
  });
}

export function useSavingsRates(scope: Scope) {
  return useQuery({
    queryKey: [...KEYS.reports, "statistics", "savings-rate", scope],
    queryFn: () =>
      call<SavingsRateYear[]>(() =>
        api.GET("/statistics/savings-rate", { params: { query: { scope } } }),
      ),
  });
}
