import { type QueryClient, useQuery } from "@tanstack/react-query";
import { api } from "./client";
import { call } from "./errors";
import type { Account, CategoryTrees } from "./types";

/** Query key roots; a booking change invalidates all three (balances and reports depend on bookings). */
export const KEYS = {
  accounts: ["accounts"] as const,
  categories: ["categories"] as const,
  bookings: ["bookings"] as const,
  reports: ["reports"] as const,
};

export function useAccounts() {
  return useQuery({
    queryKey: KEYS.accounts,
    queryFn: () => call<Account[]>(() => api.GET("/accounts")),
  });
}

export function useCategories() {
  return useQuery({
    queryKey: KEYS.categories,
    queryFn: () => call<CategoryTrees>(() => api.GET("/categories")),
    staleTime: 5 * 60_000,
  });
}

/** After a booking was created, changed or deleted. */
export function invalidateAfterBookingChange(client: QueryClient): Promise<unknown> {
  return Promise.all([
    client.invalidateQueries({ queryKey: KEYS.bookings }),
    client.invalidateQueries({ queryKey: KEYS.accounts }),
    client.invalidateQueries({ queryKey: KEYS.reports }),
  ]);
}
