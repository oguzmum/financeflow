import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import type {
  CompoundInterest,
  SavingsPlan,
  SavingsPlanAllocation,
  SavingsPlanEtfInput,
} from "../../api/types";

const KEY = ["savings-plan"] as const;

export function useSavingsPlan() {
  return useQuery({
    queryKey: KEY,
    queryFn: () => call<SavingsPlan>(() => api.GET("/savings-plan")),
  });
}

/** € per ETF for `rate`; only asked when the list is at 100,0 % and the rate is positive. */
export function useAllocation(rate: number | null, enabled: boolean) {
  return useQuery({
    queryKey: [...KEY, "allocation", rate],
    enabled: enabled && rate !== null && rate > 0,
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<SavingsPlanAllocation>(() =>
        api.GET("/savings-plan/allocation", { params: { query: { rate: rate! } } }),
      ),
  });
}

export function useCompound(start: number, returnPermille: number, rates: readonly number[]) {
  return useQuery({
    queryKey: [...KEY, "compound", start, returnPermille, rates.join(",")],
    enabled: rates.length > 0,
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<CompoundInterest>(() =>
        api.GET("/savings-plan/compound", {
          params: { query: { start, return: returnPermille, rates: [...rates] } },
        }),
      ),
  });
}

export function useReplaceSavingsPlan() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (etfs: SavingsPlanEtfInput[]) =>
      call<SavingsPlan>(() => api.PUT("/savings-plan", { body: { etfs } })),
    onSuccess: (plan) => {
      client.setQueryData(KEY, plan);
      return client.invalidateQueries({ queryKey: [...KEY, "allocation"] });
    },
  });
}
