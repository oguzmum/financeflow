import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call, errorMessage } from "../../api/errors";
import { KEYS, invalidateAfterBookingChange } from "../../api/queries";
import type {
  BookingOrigin,
  Occurrence,
  StandingOrder,
  StandingOrderOverview,
  StandingOrderSummary,
} from "../../api/types";
import { formatDate } from "../../lib/format";
import type { YearMonth } from "./model";

/** Monthly overview of one account, computed by the server on every request (ADR-0009 §5). */
export function useOverview(accountId: number | undefined, { year, month }: YearMonth) {
  return useQuery({
    queryKey: [...KEYS.standingOrders, "overview", accountId, year, month],
    enabled: accountId !== undefined,
    queryFn: () =>
      call<StandingOrderOverview>(() =>
        api.GET("/standing-orders/overview", {
          params: { query: { accountId: accountId!, year, month } },
        }),
      ),
  });
}

/** Every order that books on the account (as source or transfer target), ended ones included. */
export function useOrders(accountId: number | undefined) {
  return useQuery({
    queryKey: [...KEYS.standingOrders, "list", accountId],
    enabled: accountId !== undefined,
    queryFn: () =>
      call<StandingOrderSummary[]>(() =>
        api.GET("/standing-orders", { params: { query: { accountId: accountId! } } }),
      ),
  });
}

/** Every order of every account, ended ones included (the "Alle" list). */
export function useAllOrders(enabled: boolean) {
  return useQuery({
    queryKey: [...KEYS.standingOrders, "list", "all"],
    enabled,
    queryFn: () => call<StandingOrderSummary[]>(() => api.GET("/standing-orders")),
  });
}

export function useOrder(id: number) {
  return useQuery({
    queryKey: [...KEYS.standingOrders, "order", id],
    queryFn: () =>
      call<StandingOrder>(() =>
        api.GET("/standing-orders/{standingOrderId}", {
          params: { path: { standingOrderId: id } },
        }),
      ),
  });
}

const ORIGIN_BATCH = 500;

/**
 * Which of these bookings a standing order produced, by booking ID (the "Dauerauftrag" badge). Asked in batches of 500
 * (the contract's limit); the ledger itself knows nothing about standing orders.
 */
export function useOrigins(bookingIds: readonly number[]) {
  const ids = [...bookingIds].sort((a, b) => a - b);
  return useQuery({
    queryKey: [...KEYS.standingOrders, "origins", ids],
    enabled: ids.length > 0,
    staleTime: 60_000,
    queryFn: async () => {
      const batches: number[][] = [];
      for (let i = 0; i < ids.length; i += ORIGIN_BATCH)
        batches.push(ids.slice(i, i + ORIGIN_BATCH));
      const results = await Promise.all(
        batches.map((batch) =>
          call<BookingOrigin[]>(() =>
            api.GET("/standing-orders/origins", { params: { query: { bookingIds: batch } } }),
          ),
        ),
      );
      return new Map(results.flat().map((origin) => [origin.bookingId, origin]));
    },
  });
}

/**
 * Skip an occurrence or undo a skip (ADR-0009 §3). Both may delete or create a booking, so overview, bookings,
 * balances and reports are refetched afterwards. `onDone` gets a German message for the page's status line.
 */
export function useOccurrenceAction({
  onDone,
  onError,
}: {
  onDone: (message: string) => void;
  onError: (message: string) => void;
}) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      orderId,
      dueDate,
      action,
    }: {
      orderId: number;
      dueDate: string;
      action: "skip" | "undo";
      name: string;
    }) => {
      const params = { path: { standingOrderId: orderId, dueDate } };
      return call<Occurrence>(() =>
        action === "skip"
          ? api.PUT("/standing-orders/{standingOrderId}/occurrences/{dueDate}/skip", { params })
          : api.DELETE("/standing-orders/{standingOrderId}/occurrences/{dueDate}/skip", {
              params,
            }),
      );
    },
    onSuccess: async (occurrence, { action, name, dueDate }) => {
      await invalidateAfterBookingChange(client);
      const date = formatDate(dueDate);
      onDone(
        action === "skip"
          ? `${name}, ${date}: ausgesetzt.`
          : occurrence.status === "booked"
            ? `${name}, ${date}: wieder aktiv und gebucht.`
            : `${name}, ${date}: wieder aktiv, wird am Fälligkeitstag gebucht.`,
      );
    },
    onError: (error) => onError(errorMessage(error)),
  });
}
