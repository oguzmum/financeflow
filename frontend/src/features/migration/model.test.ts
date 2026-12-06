import { describe, expect, it } from "vitest";
import type { ImportBatch, ImportPreview } from "../../api/types";
import {
  MAX_FILE_BYTES,
  bookingCount,
  fileError,
  formatSize,
  hasExpired,
  linesExplained,
  nextStart,
  runStatus,
  sourceLabel,
  splitProblems,
  stepOf,
  unmappedSummary,
} from "./model";

const preview = (partial: Partial<ImportPreview> = {}): ImportPreview => ({
  dataLines: 20,
  income: 3,
  expenses: 10,
  transfers: 2,
  corrections: 1,
  ignored: 2,
  accounts: [],
  problems: [],
  unmappedYaml: "",
  firstImport: true,
  unmappedAccounts: [],
  unmappedCategories: [],
  chosen: [],
  ...partial,
});

const batch = (state: ImportBatch["state"], failure?: string): ImportBatch => ({
  id: "b",
  state,
  failure,
  preview: preview(),
});

describe("stepOf", () => {
  it("follows the batch state", () => {
    expect(stepOf(null)).toBe(1);
    expect(stepOf(batch("discarded"))).toBe(1);
    expect(stepOf(batch("blocked"))).toBe(2);
    expect(stepOf(batch("ready"))).toBe(3);
    expect(stepOf(batch("committing"))).toBe(4);
    expect(stepOf(batch("committed"))).toBe(4);
    expect(stepOf(batch("failed"))).toBe(4);
  });

  it("tells an expired batch from one I discarded", () => {
    expect(hasExpired(batch("discarded", "expired after 60 minutes"))).toBe(true);
    expect(hasExpired(batch("discarded"))).toBe(false);
    expect(hasExpired(batch("blocked", "expired"))).toBe(false);
  });
});

describe("counts", () => {
  it("counts a transfer as one booking but two lines", () => {
    expect(bookingCount(preview())).toBe(16);
    expect(linesExplained(preview())).toBe(true);
    expect(linesExplained(preview({ dataLines: 21 }))).toBe(false);
  });
});

describe("problems", () => {
  const problems = [
    { type: "unmapped_account" as const, message: "account 'Karte' isn't mapped" },
    { type: "invalid_line" as const, lineNo: 7, message: "bad amount" },
    { type: "unmapped_category" as const, message: "a" },
    { type: "unmapped_category" as const, message: "b" },
  ];

  it("separates unmapped names from other problems", () => {
    const { unmapped, other } = splitProblems(problems);
    expect(unmapped).toHaveLength(3);
    expect(other).toEqual([problems[1]]);
    expect(unmappedSummary(unmapped)).toBe("1 Konto, 2 Kategorien");
    expect(unmappedSummary(unmapped.slice(2))).toBe("1 Kategorie");
  });
});

describe("files", () => {
  it("checks presence, emptiness and the server limit", () => {
    expect(fileError(undefined, "Der Export")).toBe("Der Export fehlt.");
    expect(fileError(new File([], "a.csv"), "Der Export")).toBe("Der Export ist leer.");
    const big = new File(["x"], "a.csv");
    Object.defineProperty(big, "size", { value: MAX_FILE_BYTES + 1 });
    expect(fileError(big, "Der Export")).toBe("Der Export ist größer als 20 MB.");
    expect(fileError(new File(["x"], "a.csv"), "Der Export")).toBeUndefined();
  });

  it("formats sizes", () => {
    expect(formatSize(18 * 1024)).toBe("18 KB");
    expect(formatSize(12)).toBe("1 KB");
    expect(formatSize(1.2 * 1024 * 1024)).toBe("1,2 MB");
  });
});

describe("later imports (ADR-0013)", () => {
  const run = (to: string, incomplete: boolean, remainingLines = 10) => ({
    id: 1,
    fileName: "CASHBOOK.csv",
    from: "2026-01-01",
    to,
    incomplete,
    firstImport: false,
    dataLines: 10,
    bookings: 9,
    ignored: 0,
    replaced: 0,
    importedAt: "2026-12-06T10:00:00Z",
    remainingLines,
  });

  it("names the month the next export starts with", () => {
    expect(nextStart([])).toBeUndefined();
    expect(nextStart([run("2026-10-31", false), run("2026-11-30", false)])).toEqual({
      month: "Dezember 2026",
      again: false,
    });
    expect(nextStart([run("2026-12-31", false)])).toEqual({ month: "Januar 2027", again: false });
    expect(nextStart([run("2026-12-31", true)])).toEqual({ month: "Dezember 2026", again: true });
  });

  it("tells how much of an import is left", () => {
    expect(runStatus(run("2026-11-30", false, 10))).toBe("ok");
    expect(runStatus(run("2026-11-30", false, 4))).toBe("partly");
    expect(runStatus(run("2026-11-30", false, 0))).toBe("replaced");
  });

  it("labels a combination like the server", () => {
    expect(sourceLabel({ type: "Exp.", category: "Lebensmittel", subcategory: "Drogerie" })).toBe(
      "Exp. · Lebensmittel · Drogerie",
    );
    expect(sourceLabel({ type: "Income", category: "Gehalt" })).toBe("Income · Gehalt");
  });
});
