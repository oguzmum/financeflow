import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { Scope } from "../../api/types";
import type { Horizon, Projection, View } from "./model";

// Under the standing-orders key: booking and standing-order changes both invalidate it

export function useProjection(view: View, scope: Scope, horizon: Horizon, variable: boolean) {
  const target = "group" in view ? { group: view.group, scope } : { account: view.account };
  return useQuery({
    queryKey: [...KEYS.standingOrders, "projection", target, horizon, variable],
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<Projection>(() =>
        api.GET("/projection", {
          params: {
            query: { ...target, months: Number(horizon), variable: variable ? undefined : false },
          },
        }),
      ),
  });
}
