import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../../api/client";
import { ApiError, call } from "../../api/errors";
import { invalidateAfterMasterDataChange } from "../../api/queries";
import type { ImportBatch } from "../../api/types";

const CURRENT = ["import", "current"] as const;

/** The server's current batch (one at a time, in memory), or null if there is none. Survives a page reload. */
export function useCurrentImport() {
  return useQuery({
    queryKey: CURRENT,
    queryFn: async () => {
      try {
        return await call<ImportBatch>(() => api.GET("/import/batches/current"));
      } catch (error) {
        if (error instanceof ApiError && error.problem?.status === 404) return null;
        throw error;
      }
    },
  });
}

/** Upload both files; the server runs the whole migration as a dry run and answers with the preview. */
export function useAnalyzeImport() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (files: { export: File; migrationFile: File }) => {
      try {
        return await call<ImportBatch>(() =>
          api.POST("/import/batches", {
            // The generated type says string (format: binary); the browser sends the File as multipart
            body: files as unknown as { export: string; migrationFile: string },
            bodySerializer: (body) => {
              const form = new FormData();
              form.append("export", body.export as unknown as File);
              form.append("migrationFile", body.migrationFile as unknown as File);
              return form;
            },
          }),
        );
      } catch (error) {
        // Spring's own 413 has no `code`, so it arrives as a generic error
        if (error instanceof ApiError && error.problem?.status === 413) {
          throw new ApiError({
            type: "about:blank",
            title: "Zu groß",
            status: 413,
            code: "PAYLOAD_TOO_LARGE",
            detail: "Die Dateien sind zu groß (höchstens 20 MB pro Datei).",
          });
        }
        throw error;
      }
    },
    onSuccess: (batch) => client.setQueryData(CURRENT, batch),
  });
}

/** Confirm a ready batch, or retry a failed one. Committed: everything else on screen is stale. */
export function useCommitImport() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) =>
      call<ImportBatch>(() =>
        api.POST("/import/batches/{batchId}/commit", { params: { path: { batchId: id } } }),
      ),
    onSuccess: async (batch) => {
      client.setQueryData(CURRENT, batch);
      if (batch.state === "committed") await invalidateAfterMasterDataChange(client);
    },
    // e.g. 404 after an app restart: show what the server has now
    onError: () => client.invalidateQueries({ queryKey: CURRENT }),
  });
}

export function useDiscardImport() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: string) =>
      call<unknown>(() =>
        api.DELETE("/import/batches/{batchId}", { params: { path: { batchId: id } } }),
      ),
    onSettled: () => client.setQueryData(CURRENT, null),
  });
}
