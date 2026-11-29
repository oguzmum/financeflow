import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { call } from "../../api/errors";
import type {
  Car,
  CarInput,
  CarSettings,
  Comparison,
  CostPreview,
  CustomField,
  CustomFieldInput,
} from "./model";

const KEY = ["car-costs"] as const;
const SETTINGS = [...KEY, "settings"] as const;
const FIELDS = [...KEY, "fields"] as const;
const CARS = [...KEY, "cars"] as const;
const COMPARISON = [...KEY, "comparison"] as const;

export function useCarSettings() {
  return useQuery({
    queryKey: SETTINGS,
    queryFn: () => call<CarSettings>(() => api.GET("/car-costs/settings")),
  });
}

export function useCustomFields() {
  return useQuery({
    queryKey: FIELDS,
    queryFn: async () =>
      (await call<{ fields: CustomField[] }>(() => api.GET("/car-costs/fields"))).fields,
  });
}

export function useCars(archived: boolean) {
  return useQuery({
    queryKey: [...CARS, archived],
    placeholderData: keepPreviousData,
    queryFn: () =>
      call<Car[]>(() => api.GET("/car-costs/candidates", { params: { query: { archived } } })),
  });
}

export function useComparison(ids: readonly number[]) {
  return useQuery({
    queryKey: [...COMPARISON, ids.join(",")],
    enabled: ids.length > 0,
    queryFn: () =>
      call<Comparison>(() =>
        api.GET("/car-costs/comparison", { params: { query: { ids: [...ids] } } }),
      ),
  });
}

/** Key figures and breakdown of the form's car while typing; `null` input = nothing to ask. */
export function usePreview(input: CarInput | null) {
  return useQuery({
    queryKey: [...KEY, "preview", input],
    enabled: input !== null,
    placeholderData: keepPreviousData,
    retry: false,
    queryFn: () => call<CostPreview>(() => api.POST("/car-costs/preview", { body: input! })),
  });
}

/** Everything computed depends on the settings and fields: refetch the cars and the comparison. */
function useRefresh() {
  const client = useQueryClient();
  return () =>
    Promise.all([
      client.invalidateQueries({ queryKey: CARS }),
      client.invalidateQueries({ queryKey: COMPARISON }),
    ]);
}

export function useSaveSettings() {
  const client = useQueryClient();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (settings: CarSettings) =>
      call<CarSettings>(() => api.PUT("/car-costs/settings", { body: settings })),
    onSuccess: (settings) => {
      client.setQueryData(SETTINGS, settings);
      return refresh();
    },
  });
}

export function useSaveFields() {
  const client = useQueryClient();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: async (fields: CustomFieldInput[]) =>
      (
        await call<{ fields: CustomField[] }>(() =>
          api.PUT("/car-costs/fields", { body: { fields } }),
        )
      ).fields,
    onSuccess: (fields) => {
      client.setQueryData(FIELDS, fields);
      return refresh();
    },
  });
}

export type CarAction =
  | { type: "create"; input: CarInput }
  | { type: "update"; id: number; input: CarInput }
  | { type: "duplicate"; id: number }
  | { type: "delete"; id: number };

export function useCarAction() {
  const client = useQueryClient();
  const refresh = useRefresh();
  return useMutation({
    mutationFn: async (action: CarAction): Promise<Car | undefined> => {
      switch (action.type) {
        case "create":
          return call<Car>(() => api.POST("/car-costs/candidates", { body: action.input }));
        case "update":
          return call<Car>(() =>
            api.PUT("/car-costs/candidates/{carId}", {
              params: { path: { carId: action.id } },
              body: action.input,
            }),
          );
        case "duplicate":
          return call<Car>(() =>
            api.POST("/car-costs/candidates/{carId}/duplicate", {
              params: { path: { carId: action.id } },
            }),
          );
        case "delete":
          await call(() =>
            api.DELETE("/car-costs/candidates/{carId}", { params: { path: { carId: action.id } } }),
          );
          return undefined;
      }
    },
    onSuccess: () => Promise.all([refresh(), client.invalidateQueries({ queryKey: FIELDS })]),
  });
}
