import type {
  ImportBatch,
  ImportPreview,
  ImportProblem,
  ImportProblemType,
  ImportRun,
  ImportSourceKey,
} from "../../api/types";
import { monthName } from "../../lib/format";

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
  period: "Zeitraum",
  gap: "Lücke",
  invalid_line: "Ungültige Zeile",
  out_of_period: "Außerhalb des Zeitraums",
  unmapped_account: "Konto ohne Zuordnung",
  unmapped_category: "Kategorie ohne Zuordnung",
  unpaired_transfer: "Umbuchung ohne Gegenstück",
  transfer_to_self: "Umbuchung auf dasselbe Konto",
  stale_ignore: "Ignorier-Eintrag ohne Treffer",
  ledger_not_empty: "Datenbank nicht leer",
  closed_account: "Geschlossenes Konto",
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

/** "Exp. · Lebensmittel · Drogerie", the same label the server uses for chosen mappings. */
export function sourceLabel(key: ImportSourceKey): string {
  return [key.type, key.category, key.subcategory].filter(Boolean).join(" · ");
}

/** "November 2026" from an ISO date. */
export function monthLabel(iso: string): string {
  const [year, month] = iso.split("-").map(Number);
  return `${monthName(month!)} ${year}`;
}

/**
 * Where the next export has to start (ADR-0013 §3): the month after the latest import, or that month again if it
 * was incomplete. `undefined` before the first import.
 */
export function nextStart(
  runs: readonly ImportRun[],
): { month: string; again: boolean } | undefined {
  const latest = [...runs].sort((a, b) => b.to.localeCompare(a.to))[0];
  if (!latest) return undefined;
  if (latest.incomplete) return { month: monthLabel(latest.to), again: true };
  const [year, month] = latest.to.split("-").map(Number);
  const next =
    month === 12 ? `${year! + 1}-01-01` : `${year}-${String(month! + 1).padStart(2, "0")}-01`;
  return { month: monthLabel(next), again: false };
}

/** How much of an import is still in the ledger after later imports replaced its period. */
export function runStatus(run: ImportRun): "ok" | "partly" | "replaced" {
  if (run.remainingLines === 0 && run.dataLines > 0) return "replaced";
  if (run.remainingLines < run.dataLines) return "partly";
  return "ok";
}
