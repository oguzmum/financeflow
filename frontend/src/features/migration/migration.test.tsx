import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { ImportBatch, ImportPreview } from "../../api/types";
import { fakeApi, problem, requestsTo } from "../../test/fakeApi";

// Node's File, not jsdom's: the request is built by Node's fetch, which rejects jsdom's File. Imported by a computed
// name because the frontend has no Node types. File contents across the realms are checked in the browser (WP-30
// log); here only that both multipart fields are sent.
const nodeBuffer = "node:buffer";
const { File } = (await import(/* @vite-ignore */ nodeBuffer)) as { File: typeof globalThis.File };

function renderAt(path: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

const ID = "6f1c1a6e-0000-4000-8000-000000000001";

// Fictional figures (the repo is public)
const PREVIEW: ImportPreview = {
  dataLines: 31,
  income: 4,
  expenses: 18,
  transfers: 3,
  corrections: 1,
  ignored: 2,
  accounts: [
    { name: "Girokonto", balance: 318015 },
    { name: "Altes Tagesgeld", balance: 0, closedOn: "2021-03-31", balanceAtClose: 0 },
  ],
  problems: [],
  unmappedYaml: "",
};

const batch = (state: ImportBatch["state"], partial: Partial<ImportBatch> = {}): ImportBatch => ({
  id: ID,
  state,
  preview: PREVIEW,
  ...partial,
});

const BLOCKED = batch("blocked", {
  preview: {
    ...PREVIEW,
    income: 0,
    expenses: 0,
    transfers: 0,
    corrections: 0,
    ignored: 0,
    accounts: [],
    problems: [
      { type: "unmapped_account", message: "account 'Kreditkarte' isn't mapped" },
      {
        type: "unmapped_category",
        message: "'Exp.' category 'Haushalt' / 'Werkzeug' isn't mapped",
      },
      { type: "invalid_line", lineNo: 4211, message: "amount '12,5x' is not a number" },
    ],
    unmappedYaml: 'accounts:\n  - name: "Kreditkarte"\n    kind: TODO\n',
  },
});

function api(current: ImportBatch | null, more: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json([]),
    "GET /categories": () => Response.json({ expense: [], income: [] }),
    "GET /import/batches/current": () =>
      current
        ? Response.json(current)
        : problem(404, "NOT_FOUND", "Diesen Import gibt es nicht (mehr)."),
    ...more,
  });
}

const csv = () => new File(["Period;Accounts\n"], "export.csv", { type: "text/csv" });
const yaml = () => new File(["accounts: []\n"], "migration.yaml");

async function chooseFiles() {
  await userEvent.upload(screen.getByLabelText("Money-Manager-Export (CSV)"), csv());
  await userEvent.upload(screen.getByLabelText("Migrationsdatei (YAML)"), yaml());
}

const step = () =>
  screen.getByRole("list", { name: "Schritte" }).querySelector("[aria-current=step]");

afterEach(() => vi.unstubAllGlobals());

describe("migration wizard", () => {
  it("uploads both files as multipart and shows the problems of a blocked batch", async () => {
    const mock = api(null, {
      "POST /import/batches": () => Response.json(BLOCKED, { status: 201 }),
    });
    renderAt("/migration");

    expect(
      await screen.findByText("Die Datenbank ist leer. Die Migration kann laufen."),
    ).toBeInTheDocument();
    expect(step()).toHaveTextContent("Dateien");
    await chooseFiles();
    await userEvent.click(screen.getByRole("button", { name: "Prüfen" }));

    expect(await screen.findByText("Blockiert: 3 Probleme")).toBeInTheDocument();
    expect(step()).toHaveTextContent("Zuordnung");
    const [request] = requestsTo(mock, "POST", "/import/batches");
    expect(request!.headers.get("content-type")).toMatch(/^multipart\/form-data; boundary=/);
    const body = await request!.text();
    expect(body).toContain('name="export"');
    expect(body).toContain('name="migrationFile"');

    expect(screen.getByLabelText("YAML-Snippet")).toHaveTextContent('name: "Kreditkarte"');
    expect(screen.getByText("1 Konto, 1 Kategorie")).toBeInTheDocument();
    const other = screen.getByRole("heading", { name: "Weitere Probleme" }).closest("article")!;
    expect(within(other).getByText("Ungültige Zeile")).toBeInTheDocument();
    expect(within(other).getByText("Zeile 4.211")).toBeInTheDocument();
  });

  it("checks the files before uploading", async () => {
    const mock = api(null);
    renderAt("/migration");
    await userEvent.click(await screen.findByRole("button", { name: "Prüfen" }));

    expect(screen.getByText("Der Export fehlt.")).toBeInTheDocument();
    expect(screen.getByText("Die Migrationsdatei fehlt.")).toBeInTheDocument();
    expect(requestsTo(mock, "POST", "/import/batches")).toHaveLength(0);
  });

  it("explains a rejected upload that is too large", async () => {
    api(null, {
      "POST /import/batches": () =>
        Response.json(
          { type: "about:blank", title: "Payload Too Large", status: 413 },
          { status: 413 },
        ),
    });
    renderAt("/migration");
    await screen.findByRole("button", { name: "Prüfen" });
    await chooseFiles();
    await userEvent.click(screen.getByRole("button", { name: "Prüfen" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("höchstens 20 MB pro Datei");
  });

  it("warns on the first step when the database already has accounts", async () => {
    api(null, {
      "GET /accounts": () =>
        Response.json([
          { id: 1, name: "Girokonto", kind: "checking", scope: "private", balance: 0 },
        ]),
    });
    renderAt("/migration");
    expect(await screen.findByText(/Es gibt schon Konten/)).toBeInTheDocument();
  });

  it("limits a long problem list and shows all on request", async () => {
    const many = Array.from({ length: 120 }, (_, i) => ({
      type: "invalid_line" as const,
      lineNo: i + 2,
      message: "bad",
    }));
    api(batch("blocked", { preview: { ...BLOCKED.preview, problems: many, unmappedYaml: "" } }));
    renderAt("/migration");

    const other = (await screen.findByRole("heading", { name: "Weitere Probleme" })).closest(
      "article",
    )!;
    expect(within(other).getAllByRole("listitem")).toHaveLength(50);
    await userEvent.click(within(other).getByRole("button", { name: "Alle 120 anzeigen" }));
    expect(within(other).getAllByRole("listitem")).toHaveLength(120);
  });

  it("shows the preview of a ready batch after a reload and commits it", async () => {
    const mock = api(batch("ready"), {
      [`POST /import/batches/${ID}/commit`]: () => Response.json(batch("committed")),
    });
    renderAt("/migration");

    expect(await screen.findByText("Bereit.")).toBeInTheDocument();
    expect(step()).toHaveTextContent("Vorschau");
    expect(screen.getByText("jede Zeile der Datei ist erklärt")).toBeInTheDocument();
    expect(
      screen.getByRole("img", { name: /31 Datenzeilen gleich 4 Einnahmen/ }),
    ).toBeInTheDocument();
    const closed = screen.getByRole("row", { name: /Altes Tagesgeld/ });
    expect(closed).toHaveTextContent("31.03.2021");

    // 4 + 18 + 3 + 1 bookings: a transfer is one booking
    await userEvent.click(screen.getByRole("button", { name: "26 Buchungen importieren" }));

    expect(
      await screen.findByRole("heading", { name: "26 Buchungen importiert" }),
    ).toBeInTheDocument();
    expect(step()).toHaveTextContent("Ergebnis");
    expect(screen.getByText("Konten angelegt, davon 1 geschlossen")).toBeInTheDocument();
    expect(requestsTo(mock, "POST", `/import/batches/${ID}/commit`)).toHaveLength(1);
  });

  it("offers retry and discard after a failed commit", async () => {
    const mock = api(
      batch("failed", { failure: "nothing was written: the ledger already has data" }),
      {
        [`POST /import/batches/${ID}/commit`]: () => Response.json(batch("committed")),
        [`DELETE /import/batches/${ID}`]: () => new Response(null, { status: 204 }),
      },
    );
    renderAt("/migration");

    expect(await screen.findByText("Fehlgeschlagen. Nichts gespeichert.")).toBeInTheDocument();
    expect(screen.getByText(/the ledger already has data/)).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Erneut versuchen" }));
    expect(
      await screen.findByRole("heading", { name: "26 Buchungen importiert" }),
    ).toBeInTheDocument();
    expect(requestsTo(mock, "POST", `/import/batches/${ID}/commit`)).toHaveLength(1);
  });

  it("discards a blocked batch and starts over", async () => {
    const mock = api(BLOCKED, {
      [`DELETE /import/batches/${ID}`]: () => new Response(null, { status: 204 }),
    });
    renderAt("/migration");

    await userEvent.click(await screen.findByRole("button", { name: "Verwerfen" }));
    expect(await screen.findByRole("heading", { name: "Dateien wählen" })).toBeInTheDocument();
    expect(requestsTo(mock, "DELETE", `/import/batches/${ID}`)).toHaveLength(1);
  });

  it("says when the last preview expired", async () => {
    api(batch("discarded", { failure: "expired after 60 minutes" }));
    renderAt("/migration");
    expect(
      await screen.findByText(/nach einer Stunde ohne Bestätigung verfallen/),
    ).toBeInTheDocument();
  });
});
