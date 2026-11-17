import type { ImportBatch, ImportPreview, ImportProblem, ImportProblemType } from "../../api/types";

/** Server limit per file (application.yaml, spring.servlet.multipart.max-file-size). */
export const MAX_FILE_BYTES = 20 * 1024 * 1024;

export type Step = 1 | 2 | 3 | 4;

export const STEPS: readonly { step: Step; label: string }[] = [
  { step: 1, label: "Dateien" },
  { step: 2, label: "Zuordnung" },
  { step: 3, label: "Vorschau" },
  { step: 4, label: "Ergebnis" },
];

/**
 * Which wizard step a batch belongs to (state-import-batch.md). No batch or a discarded one: start over with the
 * files. Blocked: fix the file and upload again. Ready: preview and confirm. Committing, committed, failed: result.
 */
export function stepOf(batch: ImportBatch | null | undefined): Step {
  switch (batch?.state) {
    case "blocked":
      return 2;
    case "ready":
      return 3;
    case "committing":
    case "committed":
    case "failed":
      return 4;
    default:
      return 1;
  }
}

/** A discarded batch that ran out of time (the server writes "expired after 60 minutes"). */
export function hasExpired(batch: ImportBatch | null | undefined): boolean {
  return batch?.state === "discarded" && (batch.failure ?? "").startsWith("expired");
}

/** Bookings the commit writes: a transfer is one booking made of two lines. */
export function bookingCount(preview: ImportPreview): number {
  return preview.income + preview.expenses + preview.transfers + preview.corrections;
}

/** Count check S-2.1: every data line is explained. */
export function linesExplained(preview: ImportPreview): boolean {
  return (
    preview.dataLines ===
    preview.income +
      preview.expenses +
      2 * preview.transfers +
      preview.corrections +
      preview.ignored
  );
}

export const PROBLEM_LABEL: Record<ImportProblemType, string> = {
  file: "Datei",
  invalid_line: "Ungültige Zeile",
  unmapped_account: "Konto ohne Zuordnung",
  unmapped_category: "Kategorie ohne Zuordnung",
  unpaired_transfer: "Umbuchung ohne Gegenstück",
  transfer_to_self: "Umbuchung auf dasselbe Konto",
  stale_ignore: "Ignorier-Eintrag ohne Treffer",
  ledger_not_empty: "Datenbank nicht leer",
  ledger_rule: "Regel verletzt",
  database: "Datenbankfehler",
};

const UNMAPPED: readonly ImportProblemType[] = ["unmapped_account", "unmapped_category"];

/** Unmapped names (fixed by pasting the YAML snippet) apart from everything else. */
export function splitProblems(problems: readonly ImportProblem[]): {
  unmapped: ImportProblem[];
  other: ImportProblem[];
} {
  return {
    unmapped: problems.filter((p) => UNMAPPED.includes(p.type)),
    other: problems.filter((p) => !UNMAPPED.includes(p.type)),
  };
}

/** Short German summary for the head of the problems list, e.g. "1 Konto, 3 Kategorien". */
export function unmappedSummary(unmapped: readonly ImportProblem[]): string {
  const accounts = unmapped.filter((p) => p.type === "unmapped_account").length;
  const categories = unmapped.length - accounts;
  return [
    accounts > 0 && `${accounts} ${accounts === 1 ? "Konto" : "Konten"}`,
    categories > 0 && `${categories} ${categories === 1 ? "Kategorie" : "Kategorien"}`,
  ]
    .filter(Boolean)
    .join(", ");
}

/** Client-side check before uploading: both files there and within the server's limit. */
export function fileError(file: File | undefined, label: string): string | undefined {
  if (!file) return `${label} fehlt.`;
  if (file.size === 0) return `${label} ist leer.`;
  if (file.size > MAX_FILE_BYTES) return `${label} ist größer als 20 MB.`;
  return undefined;
}

/** "1,2 MB", "18 KB" */
export function formatSize(bytes: number): string {
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  return `${(bytes / (1024 * 1024)).toLocaleString("de-DE", { maximumFractionDigits: 1 })} MB`;
}
