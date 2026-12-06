import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../api/client";
import { call } from "../api/errors";
import type { CaptureSetting, SystemInfo } from "../api/types";

export const SYSTEM_INFO_KEY = ["system-info"] as const;

/** Name, version and the capture toggle; loaded once per app start. */
export function useSystemInfo() {
  return useQuery({
    queryKey: SYSTEM_INFO_KEY,
    queryFn: async () => {
      const { data, error } = await api.GET("/system/info");
      if (error || !data) throw new Error("Systeminfo nicht erreichbar");
      return data;
    },
    staleTime: Infinity,
  });
}

/**
 * Whether bookings are captured in FinanceFlow (WP-53). False while Money Manager is the source, and while the server
 * hasn't answered yet: a capture button that appears late is better than one that only fails with `CAPTURE_DISABLED`.
 */
export function useCaptureEnabled(): boolean {
  return useSystemInfo().data?.capture.enabled === true;
}

/** Switches capture on or off; afterwards everything is loaded again (switching on may book standing orders). */
export function useSetCaptureEnabled() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (enabled: boolean) =>
      call<CaptureSetting>(() => api.PUT("/system/capture", { body: { enabled } })),
    onSuccess: async (capture) => {
      client.setQueryData<SystemInfo>(SYSTEM_INFO_KEY, (info) => info && { ...info, capture });
      await client.invalidateQueries({
        predicate: (query) => query.queryKey[0] !== SYSTEM_INFO_KEY[0],
      });
    },
  });
}
