import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call, errorMessage } from "../../api/errors";
import { KEYS, invalidateAfterBookingChange } from "../../api/queries";
import type {
  ActiveRepaymentPlanView,
  Financing,
  FinancingCreate,
  FinancingPayment,
  FinancingPaymentKind,
  FinancingPreview,
  FinancingSummary,
  RepaymentComparison,
  RepaymentComparisonInput,
  RepaymentPlan,
  RepaymentPlanInput,
  RepaymentSettings,
  RepaymentSettingsView,
} from "../../api/types";
import { formatDate } from "../../lib/format";

/** All financings, paid-off ones included (ADR-0010). */
export function useFinancings(enabled = true) {
  return useQuery({
    queryKey: [...KEYS.financings, "list"],
    enabled,
    queryFn: () => call<FinancingSummary[]>(() => api.GET("/financings")),
  });
}

export function useFinancing(id: number) {
  return useQuery({
    queryKey: [...KEYS.financings, "detail", id],
    enabled: Number.isSafeInteger(id),
    queryFn: () =>
      call<Financing>(() =>
        api.GET("/financings/{financingId}", { params: { path: { financingId: id } } }),
      ),
  });
}

/** The computed schedule, one row per payment (ADR-0010 §2). */
export function useSchedule(id: number) {
  return useQuery({
    queryKey: [...KEYS.financings, "schedule", id],
    enabled: Number.isSafeInteger(id),
    queryFn: () =>
      call<FinancingPayment[]>(() =>
        api.GET("/financings/{financingId}/schedule", {
          params: { path: { financingId: id } },
        }),
      ),
  });
}

/** Live preview of the create form; `input` is undefined while the form is incomplete. */
export function usePreview(input: FinancingCreate | undefined) {
  return useQuery({
    queryKey: [...KEYS.financings, "preview", input],
    enabled: input !== undefined,
    retry: false,
    staleTime: 60_000,
    queryFn: () => call<FinancingPreview>(() => api.POST("/financings/preview", { body: input! })),
  });
}

/** The saved repayment plans, at most one per financing (ADR-0015). */
export function useRepaymentPlans() {
  return useQuery({
    queryKey: [...KEYS.financings, "plans"],
    queryFn: () => call<RepaymentPlan[]>(() => api.GET("/repayment-plans")),
  });
}

/**
 * The plan in force over all financings: the one calculation that every page shows (ADR-0015 §4). Under the
 * standing-orders key like the projection, because both follow from the same data.
 */
export function useActiveRepaymentPlan() {
  return useQuery({
    queryKey: [...KEYS.standingOrders, "repayment-plan"],
    queryFn: () => call<ActiveRepaymentPlanView>(() => api.GET("/repayment-plan")),
  });
}

const SETTINGS_KEY = ["repayment-settings"] as const;

/** The assumptions of every scenario, or what the standing orders suggest. */
export function useRepaymentSettings() {
  return useQuery({
    queryKey: SETTINGS_KEY,
    queryFn: () => call<RepaymentSettingsView>(() => api.GET("/repayment-settings")),
  });
}

export function useSaveRepaymentSettings() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: RepaymentSettings) =>
      call<RepaymentSettingsView>(() => api.PUT("/repayment-settings", { body })),
    onSuccess: (view) => client.setQueryData(SETTINGS_KEY, view),
  });
}

/** The scenarios; `input` is undefined while the form is incomplete. */
export function useRepaymentComparison(id: number, input: RepaymentComparisonInput | undefined) {
  return useQuery({
    queryKey: [...KEYS.financings, "comparison", id, input],
    enabled: input !== undefined,
    retry: false,
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<RepaymentComparison>(() =>
        api.POST("/repayment-plans/{financingId}/comparison", {
          params: { path: { financingId: id } },
          body: input!,
        }),
      ),
  });
}

export function useSaveRepaymentPlan(id: number, report: Report) {
  const client = useQueryClient();
  return useFinancingMutation(
    (body: RepaymentPlanInput) =>
      call<RepaymentPlan>(() =>
        api.PUT("/repayment-plans/{financingId}", { params: { path: { financingId: id } }, body }),
      ),
    {
      onDone: () => {
        void client.invalidateQueries({ queryKey: SETTINGS_KEY });
        report.onDone?.("Aktiviert. Der Plan gilt jetzt überall.");
      },
      onError: report.onError,
    },
  );
}

export function useDeleteRepaymentPlan(id: number, report: Report) {
  return useFinancingMutation(
    () =>
      call<void>(() =>
        api.DELETE("/repayment-plans/{financingId}", { params: { path: { financingId: id } } }),
      ),
    { onDone: () => report.onDone?.("Plan gelöscht."), onError: report.onError },
  );
}

/**
 * Any change of a financing: refetch the financing, overview, bookings, balances and the projection (which hangs below
 * the standing-orders key).
 */
function useFinancingMutation<A>(
  run: (args: A) => Promise<unknown>,
  { onDone, onError }: { onDone?: (args: A) => void; onError?: (message: string) => void },
) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: run,
    onSuccess: async (_, args) => {
      await invalidateAfterBookingChange(client);
      onDone?.(args);
    },
    onError: (error) => onError?.(errorMessage(error)),
  });
}

export function useCreateFinancing(key: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: FinancingCreate) =>
      call<Financing>(() =>
        api.POST("/financings", {
          params: { header: { "Idempotency-Key": key } },
          body: input,
        }),
      ),
    onSuccess: () => invalidateAfterBookingChange(client),
  });
}

type Report = { onDone?: (message: string) => void; onError?: (message: string) => void };

export function useUpdateFinancing(id: number, report: Report) {
  return useFinancingMutation(
    (body: { name: string; note?: string }) =>
      call<Financing>(() =>
        api.PATCH("/financings/{financingId}", { params: { path: { financingId: id } }, body }),
      ),
    { onDone: () => report.onDone?.("Gespeichert."), onError: report.onError },
  );
}

export function useDeleteFinancing(id: number, report: Report & { onDeleted: () => void }) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () =>
      call<void>(() =>
        api.DELETE("/financings/{financingId}", { params: { path: { financingId: id } } }),
      ),
    onSuccess: async () => {
      client.removeQueries({ queryKey: [...KEYS.financings, "detail", id] });
      await Promise.all([
        client.invalidateQueries({ queryKey: KEYS.financings }),
        client.invalidateQueries({ queryKey: KEYS.standingOrders }),
      ]);
      report.onDeleted();
    },
    onError: (error) => report.onError?.(errorMessage(error)),
  });
}

export function useAddTerms(id: number, report: Report) {
  return useFinancingMutation(
    (body: { validFrom: string; interestRate: number; installment: number }) =>
      call<Financing>(() =>
        api.POST("/financings/{financingId}/terms", {
          params: { path: { financingId: id } },
          body: { ...body, assumed: false },
        }),
      ),
    {
      onDone: ({ validFrom }) =>
        report.onDone?.(`Konditionen ab ${formatDate(validFrom)} gespeichert.`),
      onError: report.onError,
    },
  );
}

export function useDeleteTerms(id: number, report: Report) {
  return useFinancingMutation(
    (validFrom: string) =>
      call<Financing>(() =>
        api.DELETE("/financings/{financingId}/terms/{validFrom}", {
          params: { path: { financingId: id, validFrom } },
        }),
      ),
    {
      onDone: (validFrom) => report.onDone?.(`Konditionen ab ${formatDate(validFrom)} gelöscht.`),
      onError: report.onError,
    },
  );
}

export function useAddExtraPayment(id: number, report: Report) {
  return useFinancingMutation(
    (body: { dueDate: string; amount: number }) =>
      call<Financing>(() =>
        api.POST("/financings/{financingId}/extra-payments", {
          params: { path: { financingId: id } },
          body,
        }),
      ),
    {
      onDone: ({ dueDate }) =>
        report.onDone?.(`Sondertilgung am ${formatDate(dueDate)} eingeplant.`),
      onError: report.onError,
    },
  );
}

export function useDeleteExtraPayment(id: number, report: Report) {
  return useFinancingMutation(
    (dueDate: string) =>
      call<Financing>(() =>
        api.DELETE("/financings/{financingId}/extra-payments/{dueDate}", {
          params: { path: { financingId: id, dueDate } },
        }),
      ),
    {
      onDone: (dueDate) => report.onDone?.(`Sondertilgung am ${formatDate(dueDate)} gelöscht.`),
      onError: report.onError,
    },
  );
}

export function useAddBalanceCheck(id: number, report: Report) {
  return useFinancingMutation(
    (body: { date: string; remaining: number }) =>
      call<Financing>(() =>
        api.POST("/financings/{financingId}/balance-checks", {
          params: { path: { financingId: id } },
          body,
        }),
      ),
    {
      onDone: ({ date }) =>
        report.onDone?.(`Restschuld zum ${formatDate(date)} abgeglichen, Plan neu berechnet.`),
      onError: report.onError,
    },
  );
}

/** Skip a payment or undo a skip (ADR-0010 §3, like ADR-0009 §3). */
export function usePaymentAction({
  onDone,
  onError,
}: {
  onDone: (message: string) => void;
  onError: (message: string) => void;
}) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({
      financingId,
      dueDate,
      kind,
      action,
    }: {
      financingId: number;
      dueDate: string;
      kind: FinancingPaymentKind;
      action: "skip" | "undo";
      name: string;
    }) => {
      const params = { path: { financingId, dueDate, kind } };
      return call<FinancingPayment>(() =>
        action === "skip"
          ? api.PUT("/financings/{financingId}/payments/{dueDate}/{kind}/skip", { params })
          : api.DELETE("/financings/{financingId}/payments/{dueDate}/{kind}/skip", { params }),
      );
    },
    onSuccess: async (payment, { action, name, dueDate }) => {
      await invalidateAfterBookingChange(client);
      const date = formatDate(dueDate);
      onDone(
        action === "skip"
          ? `${name}, ${date}: ausgesetzt.`
          : payment.status === "booked"
            ? `${name}, ${date}: wieder aktiv und gebucht.`
            : `${name}, ${date}: wieder aktiv, wird am Fälligkeitstag gebucht.`,
      );
    },
    onError: (error) => onError(errorMessage(error)),
  });
}
