import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { ImportBatch, ImportPreview } from "../../api/types";
import { fakeApi, problem, requestsTo, systemInfo } from "../../test/fakeApi";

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
    { name: "Girokonto", balance: 318015, created: true },
    {
      name: "Altes Tagesgeld",
      balance: 0,
      closedOn: "2021-03-31",
      balanceAtClose: 0,
      created: true,
    },
  ],
  problems: [],
  unmappedYaml: "",
  period: {
    fileName: "CASHBOOK_2019-08-01~2026-11-30.csv",
    from: "2019-08-01",
    to: "2026-11-30",
    incomplete: false,
  },
  firstImport: true,
  unmappedAccounts: [],
  unmappedCategories: [],
  chosen: [],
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

const GIRO = { id: 1, name: "Girokonto", kind: "checking", scope: "private", balance: 0 };

const RUNS = [
  {
    id: 2,
    fileName: "CASHBOOK_2026-11-01~2026-11-30.csv",
    from: "2026-11-01",
    to: "2026-11-30",
    incomplete: true,
    firstImport: false,
    dataLines: 12,
    bookings: 11,
    ignored: 0,
    replaced: 0,
    importedAt: "2026-11-15T18:00:00Z",
    remainingLines: 12,
  },
  {
    id: 1,
    fileName: "CASHBOOK_2019-08-01~2026-10-31.csv",
    from: "2019-08-01",
    to: "2026-10-31",
    incomplete: false,
    firstImport: true,
    dataLines: 9000,
    bookings: 8000,
    ignored: 2,
    replaced: 0,
    importedAt: "2026-11-01T18:00:00Z",
    remainingLines: 8990,
  },
];

const TREE = {
  income: [],
  expense: [
    {
      id: 10,
      name: "Wohnen",
      kind: "expense",
      costType: "fixed",
      archived: false,
      subcategories: [
        {
          id: 12,
          name: "Werkzeug",
          kind: "expense",
          parentId: 10,
          archived: false,
          subcategories: [],
        },
        { id: 13, name: "Alt", kind: "expense", parentId: 10, archived: true, subcategories: [] },
      ],
    },
  ],
};

const LATER: ImportPreview = {
  ...PREVIEW,
  dataLines: 14,
  income: 1,
  expenses: 11,
  transfers: 1,
  corrections: 0,
  ignored: 0,
  accounts: [
    { name: "Girokonto", balance: 120000, created: false },
    { name: "Visa", balance: -2000, created: true },
  ],
  period: {
    fileName: "CASHBOOK_2026-11-01~2026-11-30.csv",
    from: "2026-11-01",
    to: "2026-11-30",
    incomplete: true,
  },
  firstImport: false,
};

const LATER_BLOCKED = batch("blocked", {
  preview: {
    ...LATER,
    income: 0,
    expenses: 0,
    transfers: 0,
    accounts: [],
    problems: [
      { type: "unmapped_account", message: "account 'Kreditkarte' isn't mapped" },
      {
        type: "unmapped_category",
        message: "'Exp.' category 'Haushalt' / 'Werkzeug' isn't mapped",
      },
    ],
    unmappedAccounts: [{ sourceName: "Kreditkarte", rows: 3 }],
    unmappedCategories: [
      { source: { type: "Exp.", category: "Haushalt", subcategory: "Werkzeug" }, rows: 1 },
    ],
  },
});

const LATER_READY = batch("ready", {
  preview: {
    ...LATER,
    replaced: {
      from: "2026-11-01",
      to: "2026-11-30",
      imported: 12,
      others: [
        {
          date: "2026-11-20",
          kind: "expense",
          amount: 999,
          account: "Girokonto",
          counterpart: "Ausgabe/Freizeit/Kino",
          note: "Kino",
        },
      ],
    },
    chosen: [
      { source: "Kreditkarte", target: "Visa", newAccount: true },
      {
        source: "Exp. · Haushalt · Werkzeug",
        target: "Ausgabe/Wohnen/Werkzeug",
        newAccount: false,
      },
    ],
  },
});

function api(current: ImportBatch | null, more: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /system/info": () => systemInfo(),
    "GET /accounts": () => Response.json([]),
    "GET /categories": () => Response.json({ expense: [], income: [] }),
    "GET /import/runs": () => Response.json([]),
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

describe("import wizard", () => {
  it("uploads both files as multipart and shows the problems of a blocked batch", async () => {
    const mock = api(null, {
      "POST /import/batches": () => Response.json(BLOCKED, { status: 201 }),
    });
    renderAt("/import");

    expect(
      await screen.findByText(
        "Die Datenbank ist leer. Der erste Import übernimmt die ganze Historie.",
      ),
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
    renderAt("/import");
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
    renderAt("/import");
    await screen.findByRole("button", { name: "Prüfen" });
    await chooseFiles();
    await userEvent.click(screen.getByRole("button", { name: "Prüfen" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("höchstens 20 MB pro Datei");
  });

  it("asks only for the export once the database has data, and lists the earlier imports", async () => {
    const mock = api(null, {
      "GET /accounts": () => Response.json([GIRO]),
      "GET /import/runs": () => Response.json(RUNS),
      "POST /import/batches": () => Response.json(LATER_BLOCKED, { status: 201 }),
    });
    renderAt("/import");

    expect(await screen.findByRole("heading", { name: "Export wählen" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Migrationsdatei (YAML)")).not.toBeInTheDocument();
    expect(
      await screen.findByText(/Der nächste Export beginnt am 1\. November 2026: Dieser Monat war/),
    ).toBeInTheDocument();
    const runs = screen.getByRole("table", { name: "Bisherige Importe" });
    expect(within(runs).getByRole("row", { name: /CASHBOOK_2026-11-01/ })).toHaveTextContent(
      "unvollständig",
    );
    expect(within(runs).getByRole("row", { name: /CASHBOOK_2019-08-01/ })).toHaveTextContent(
      "teilweise ersetzt",
    );

    await userEvent.upload(screen.getByLabelText("Money-Manager-Export (CSV)"), csv());
    await userEvent.click(screen.getByRole("button", { name: "Prüfen" }));
    await screen.findByText("Blockiert: 2 Probleme");
    const body = await requestsTo(mock, "POST", "/import/batches")[0]!.text();
    expect(body).toContain('name="export"');
    expect(body).not.toContain('name="migrationFile"');
  });

  it("maps new names in the wizard and sends the choices", async () => {
    const mock = api(LATER_BLOCKED, {
      "GET /accounts": () => Response.json([GIRO]),
      "GET /categories": () => Response.json(TREE),
      [`POST /import/batches/${ID}/mappings`]: () => Response.json(LATER_READY),
    });
    renderAt("/import");

    const form = (
      await screen.findByRole("heading", { name: "Neue Namen aus Money Manager zuordnen" })
    ).closest("article")!;
    expect(within(form).getByText("Kreditkarte")).toBeInTheDocument();
    const submit = within(form).getByRole("button", { name: "Zuordnen und erneut prüfen" });
    expect(submit).toBeDisabled(); // the category isn't chosen yet

    const account = within(form).getByRole("group", { name: /Konto Kreditkarte/ });
    await userEvent.clear(within(account).getByLabelText("Name"));
    await userEvent.type(within(account).getByLabelText("Name"), "Visa");
    const category = within(form).getByRole("group", { name: /Exp\. · Haushalt · Werkzeug/ });
    await userEvent.selectOptions(
      within(category).getByLabelText("Zuordnen zu"),
      "Wohnen › Werkzeug",
    );
    await userEvent.click(submit);

    expect(await screen.findByText("Bereit.")).toBeInTheDocument();
    const [request] = requestsTo(mock, "POST", `/import/batches/${ID}/mappings`);
    expect(await request!.json()).toEqual({
      accounts: [
        {
          sourceName: "Kreditkarte",
          newAccount: { name: "Visa", kind: "checking", scope: "private" },
        },
      ],
      categories: [
        { source: { type: "Exp.", category: "Haushalt", subcategory: "Werkzeug" }, categoryId: 12 },
      ],
    });
  });

  it("shows what a later import replaces, the incomplete month and the chosen mappings", async () => {
    api(LATER_READY, { "GET /accounts": () => Response.json([GIRO]) });
    renderAt("/import");

    const replaced = (await screen.findByRole("heading", { name: "Wird ersetzt" })).closest(
      "article",
    )!;
    expect(replaced).toHaveTextContent("13 Buchungen im Zeitraum werden gelöscht");
    expect(replaced).toHaveTextContent("1 nicht aus einem Import");
    expect(within(replaced).getByRole("row", { name: /Kino/ })).toHaveTextContent("20.11.2026");
    expect(screen.getAllByText("unvollständig").length).toBeGreaterThan(0);
    expect(screen.getByText(/November 2026 läuft noch/)).toBeInTheDocument();
    const chosen = screen
      .getByRole("heading", { name: "Gewählte Zuordnungen" })
      .closest("article")!;
    expect(chosen).toHaveTextContent("Kreditkarte");
    expect(chosen).toHaveTextContent("neues Konto");
    expect(screen.getByRole("row", { name: /Visa/ })).toHaveTextContent("neu");
  });

  it("redirects the old /migration path", async () => {
    api(null);
    renderAt("/migration");
    expect(
      await screen.findByRole("heading", { level: 1, name: "Import aus Money Manager" }),
    ).toBeInTheDocument();
  });

  it("limits a long problem list and shows all on request", async () => {
    const many = Array.from({ length: 120 }, (_, i) => ({
      type: "invalid_line" as const,
      lineNo: i + 2,
      message: "bad",
    }));
    api(batch("blocked", { preview: { ...BLOCKED.preview, problems: many, unmappedYaml: "" } }));
    renderAt("/import");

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
    renderAt("/import");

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

    // the next month starts from the first step again
    await userEvent.click(screen.getByRole("button", { name: "Weiteren Export importieren" }));
    expect(step()).toHaveTextContent("Dateien");
  });

  it("offers retry and discard after a failed commit", async () => {
    const mock = api(
      batch("failed", { failure: "nothing was written: the ledger already has data" }),
      {
        [`POST /import/batches/${ID}/commit`]: () => Response.json(batch("committed")),
        [`DELETE /import/batches/${ID}`]: () => new Response(null, { status: 204 }),
      },
    );
    renderAt("/import");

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
    renderAt("/import");

    await userEvent.click(await screen.findByRole("button", { name: "Verwerfen" }));
    expect(await screen.findByRole("heading", { name: "Dateien wählen" })).toBeInTheDocument();
    expect(requestsTo(mock, "DELETE", `/import/batches/${ID}`)).toHaveLength(1);
  });

  it("says when the last preview expired", async () => {
    api(batch("discarded", { failure: "expired after 60 minutes" }));
    renderAt("/import");
    expect(
      await screen.findByText(/nach einer Stunde ohne Bestätigung verfallen/),
    ).toBeInTheDocument();
  });
});

describe("capture switch (WP-53)", () => {
  it("switches capture on and shows since when", async () => {
    const mock = api(null, {
      "GET /system/info": () => systemInfo(false),
      "PUT /system/capture": () => Response.json({ enabled: true, enabledSince: "2026-12-06" }),
    });
    renderAt("/import");
    const toggle = await screen.findByRole("switch", {
      name: "Buchungen in FinanceFlow erfassen",
    });
    await waitFor(() => expect(toggle).toBeEnabled());
    expect(toggle).not.toBeChecked();
    expect(screen.getByText(/Aus: Die Buchungen kommen nur aus Money Manager/)).toBeInTheDocument();

    await userEvent.click(toggle);
    expect(await screen.findByText(/An seit 06\.12\.2026/)).toBeInTheDocument();
    expect(toggle).toBeChecked();
    expect(await requestsTo(mock, "PUT", "/system/capture")[0]!.json()).toEqual({
      enabled: true,
    });
  });
});
