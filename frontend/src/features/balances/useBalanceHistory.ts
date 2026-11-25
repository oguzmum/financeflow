import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { Scope } from "../../api/types";
import type { View } from "../projection/model";
import type { BalanceHistory, TrendRange } from "./model";

// Under the reports key: booking changes invalidate it like the other read models

export function useBalanceHistory(view: View, scope: Scope, range: TrendRange) {
  const target = "group" in view ? { group: view.group, scope } : { account: view.account };
  return useQuery({
    queryKey: [...KEYS.reports, "balance-history", target, range],
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<BalanceHistory>(() =>
        api.GET("/balance-history", { params: { query: { ...target, range } } }),
      ),
  });
}
