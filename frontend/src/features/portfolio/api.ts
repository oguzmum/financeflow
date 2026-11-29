import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { Scope } from "../../api/types";
import type {
  HoldingPosition,
  HoldingPositionInput,
  HoldingValuation,
  HoldingValuationDraft,
  HoldingValuationInput,
  Portfolio,
} from "./model";

// Under the reports key: booking changes move the market value (flows since the valuation) like the other read models
const KEY = [...KEYS.reports, "portfolio"] as const;

export function usePortfolio(scope: Scope) {
  return useQuery({
    queryKey: [...KEY, scope],
    placeholderData: keepPreviousData,
    queryFn: () => call<Portfolio>(() => api.GET("/portfolio", { params: { query: { scope } } })),
  });
}

export function useValuations(accountId: number | undefined) {
  return useQuery({
    queryKey: [...KEY, "valuations", accountId],
    enabled: accountId !== undefined,
    queryFn: () =>
      call<HoldingValuation[]>(() =>
        api.GET("/portfolio/accounts/{accountId}/valuations", {
          params: { path: { accountId: accountId! } },
        }),
      ),
  });
}

export function useValuationDraft(accountId: number, date: string | undefined) {
  return useQuery({
    queryKey: [...KEY, "draft", accountId, date],
    enabled: date !== undefined,
    staleTime: Infinity,
    queryFn: () =>
      call<HoldingValuationDraft>(() =>
        api.GET("/portfolio/accounts/{accountId}/valuations/draft", {
          params: { path: { accountId }, query: { date: date! } },
        }),
      ),
  });
}

/**
 * Valuations and positions change the market value everywhere (balances, projection, savings plan), so a write
 * refreshes all read models.
 */
function useRefreshAll() {
  const client = useQueryClient();
  return () => client.invalidateQueries();
}

export function useSaveValuation(accountId: number) {
  const refresh = useRefreshAll();
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: HoldingValuationInput }) =>
      id === undefined
        ? call<HoldingValuation>(() =>
            api.POST("/portfolio/accounts/{accountId}/valuations", {
              params: { path: { accountId } },
              body: input,
            }),
          )
        : call<HoldingValuation>(() =>
            api.PUT("/portfolio/valuations/{valuationId}", {
              params: { path: { valuationId: id } },
              body: input,
            }),
          ),
    onSuccess: refresh,
  });
}

export function useDeleteValuation() {
  const refresh = useRefreshAll();
  return useMutation({
    mutationFn: (id: number) =>
      call<void>(() =>
        api.DELETE("/portfolio/valuations/{valuationId}", {
          params: { path: { valuationId: id } },
        }),
      ),
    onSuccess: refresh,
  });
}

export function useReplacePositions(accountId: number) {
  const refresh = useRefreshAll();
  return useMutation({
    mutationFn: (positions: HoldingPositionInput[]) =>
      call<{ positions: HoldingPosition[] }>(() =>
        api.PUT("/portfolio/accounts/{accountId}/positions", {
          params: { path: { accountId } },
          body: { positions },
        }),
      ),
    onSuccess: refresh,
  });
}
