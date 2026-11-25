import { type QueryClient, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import { KEYS } from "../../api/queries";
import type { WishItem, WishItemInput, WishList, WishStatus, WishlistSettings } from "./model";

const WISHLIST = ["wishlist"] as const;

export function useWishList(status: WishStatus) {
  return useQuery({
    queryKey: [...WISHLIST, "items", status],
    queryFn: () =>
      call<WishList>(() => api.GET("/wishlist/items", { params: { query: { status } } })),
  });
}

export function useWishlistSettings() {
  return useQuery({
    queryKey: [...WISHLIST, "settings"],
    queryFn: () => call<WishlistSettings>(() => api.GET("/wishlist/settings")),
  });
}

/** Any wish or settings change: the lists, and the reports with the planned wishlist line (WP-48). */
function invalidate(client: QueryClient): Promise<unknown> {
  return Promise.all([
    client.invalidateQueries({ queryKey: WISHLIST }),
    client.invalidateQueries({ queryKey: KEYS.reports }),
  ]);
}

export type WishAction =
  | { type: "create"; body: WishItemInput }
  | { type: "update"; id: number; body: WishItemInput }
  | { type: "buy"; id: number; paidPrice: number; closedOn: string }
  | { type: "drop"; id: number; closedOn: string; dropReason?: string }
  | { type: "reopen"; id: number }
  | { type: "delete"; id: number };

function send(action: WishAction): Promise<WishItem | undefined> {
  const path = { wishId: action.type === "create" ? 0 : action.id };
  switch (action.type) {
    case "create":
      return call<WishItem>(() => api.POST("/wishlist/items", { body: action.body }));
    case "update":
      return call<WishItem>(() =>
        api.PUT("/wishlist/items/{wishId}", { params: { path }, body: action.body }),
      );
    case "buy":
      return call<WishItem>(() =>
        api.POST("/wishlist/items/{wishId}/buy", {
          params: { path },
          body: { paidPrice: action.paidPrice, closedOn: action.closedOn },
        }),
      );
    case "drop":
      return call<WishItem>(() =>
        api.POST("/wishlist/items/{wishId}/drop", {
          params: { path },
          body: { closedOn: action.closedOn, dropReason: action.dropReason },
        }),
      );
    case "reopen":
      return call<WishItem>(() =>
        api.POST("/wishlist/items/{wishId}/reopen", { params: { path } }),
      );
    case "delete":
      return call<undefined>(() => api.DELETE("/wishlist/items/{wishId}", { params: { path } }));
  }
}

/** One mutation for every wish change; the caller reacts in `onSuccess`/`onError` of `mutate`. */
export function useWishAction() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: send,
    onSuccess: () => invalidate(client),
  });
}

export function useSaveSettings() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: WishlistSettings) =>
      call<WishlistSettings>(() => api.PUT("/wishlist/settings", { body })),
    onSuccess: () => invalidate(client),
  });
}
