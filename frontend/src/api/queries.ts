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
  standingOrders: ["standing-orders"] as const,
  financings: ["financings"] as const,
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

/**
 * After accounts or categories changed. Bookings and reports show their names (and a balance correction books), so
 * everything is refetched; master data changes are rare.
 */
export function invalidateAfterMasterDataChange(client: QueryClient): Promise<unknown> {
  return Promise.all([
    client.invalidateQueries({ queryKey: KEYS.accounts }),
    client.invalidateQueries({ queryKey: KEYS.categories }),
    client.invalidateQueries({ queryKey: KEYS.bookings }),
    client.invalidateQueries({ queryKey: KEYS.reports }),
  ]);
}

/**
 * After a category merge, move or re-assignment (WP-45): the tree, every booking list and report, and everything that
 * names a category (standing orders, financings, the wishlist's planned category).
 */
export function invalidateAfterRestructure(client: QueryClient): Promise<unknown> {
  return Promise.all([
    invalidateAfterMasterDataChange(client),
    client.invalidateQueries({ queryKey: KEYS.standingOrders }),
    client.invalidateQueries({ queryKey: KEYS.financings }),
    client.invalidateQueries({ queryKey: ["wishlist"] }),
  ]);
}

/**
 * After a booking was created, changed or deleted. Standing orders and financings too: deleting a produced booking
 * skips its occurrence or payment (ADR-0009 §3), and skipping or undoing one deletes or creates a booking.
 */
export function invalidateAfterBookingChange(client: QueryClient): Promise<unknown> {
  return Promise.all([
    client.invalidateQueries({ queryKey: KEYS.bookings }),
    client.invalidateQueries({ queryKey: KEYS.accounts }),
    client.invalidateQueries({ queryKey: KEYS.reports }),
    client.invalidateQueries({ queryKey: KEYS.standingOrders }),
    client.invalidateQueries({ queryKey: KEYS.financings }),
  ]);
}
