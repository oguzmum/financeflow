import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";
import { ACCOUNTS, TREES, fakeApi, systemInfo } from "./test/fakeApi";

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

const sidebar = () => screen.getByRole("navigation", { name: "Hauptnavigation" });
const bottomBar = () => screen.getByRole("navigation", { name: "Hauptnavigation mobil" });

describe("App shell", () => {
  beforeEach(() => {
    fakeApi({
      "GET /system/info": () => systemInfo(true, "1.2.3"),
      "GET /accounts": () => Response.json(ACCOUNTS),
      "GET /categories": () => Response.json(TREES),
      "GET /bookings": () => Response.json({ items: [] }),
    });
  });
  afterEach(() => vi.unstubAllGlobals());

  it("renders the page for the route inside the shell", async () => {
    renderAt("/buchungen");
    expect(screen.getByRole("heading", { level: 1, name: "Buchungen" })).toBeInTheDocument();
    expect(within(sidebar()).getByRole("link", { name: "Buchungen" })).toHaveAttribute(
      "aria-current",
      "page",
    );
    expect(within(sidebar()).getByRole("link", { name: "Übersicht" })).not.toHaveAttribute(
      "aria-current",
    );
  });

  it("navigates via the sidebar", async () => {
    renderAt("/");
    await userEvent.click(within(sidebar()).getByRole("link", { name: "Kategorien" }));
    expect(screen.getByRole("heading", { level: 1, name: "Kategorien" })).toBeInTheDocument();
  });

  it("marks the grouping tab of the bottom bar as current", () => {
    renderAt("/einnahmen");
    expect(within(bottomBar()).getByRole("link", { name: "Auswertung" })).toHaveAttribute(
      "aria-current",
      "page",
    );
  });

  it("marks 'Mehr' for master data pages and lists them on the more page", async () => {
    renderAt("/konten");
    const more = within(bottomBar()).getByRole("link", { name: "Mehr" });
    expect(more).toHaveAttribute("aria-current", "page");
    await userEvent.click(more);
    expect(screen.getByRole("heading", { level: 1, name: "Mehr" })).toBeInTheDocument();
    const main = screen.getByRole("main");
    expect(within(main).getByRole("link", { name: "Import" })).toHaveAttribute("href", "/import");
  });

  it("opens and closes the capture sheet from the FAB", async () => {
    fakeApi({
      "GET /system/info": () => systemInfo(true, "1.2.3"),
      "GET /accounts": () => Response.json(ACCOUNTS),
      "GET /categories": () => Response.json(TREES),
      "GET /bookings": () => Response.json({ items: [] }),
    });
    renderAt("/");
    await userEvent.click(
      await within(bottomBar()).findByRole("button", { name: "Buchung erfassen" }),
    );
    const sheet = screen.getByRole("dialog", { name: "Buchung erfassen" });
    expect(await within(sheet).findByLabelText("Betrag")).toHaveFocus();
    await userEvent.click(within(sheet).getByRole("button", { name: "Schließen" }));
    expect(screen.queryByLabelText("Betrag")).not.toBeInTheDocument();
  });

  it("shows the server version", async () => {
    renderAt("/");
    expect(await screen.findByText("Version 1.2.3")).toBeInTheDocument();
  });

  it("says so when the server is unreachable", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response(null, { status: 503 })),
    );
    renderAt("/");
    expect(await screen.findByText("Server nicht erreichbar")).toBeInTheDocument();
  });

  it("shows backup warnings on every page and the details on the more page", async () => {
    fakeApi({
      "GET /system/info": () => systemInfo(true, "1.2.3"),
      "GET /system/backup": () =>
        Response.json({
          state: "warning",
          warnings: ["Die letzte Sicherung ist vom 17.10.2026, 12:31 Uhr, also älter als 35 Tage."],
          lastDumpAt: "2026-10-17T12:31:00+02:00",
          lastRunAt: "2026-10-17T12:31:00+02:00",
          lastRunOk: true,
        }),
    });
    renderAt("/mehr");

    const banner = await screen.findByRole("region", { name: "Datensicherung prüfen" });
    expect(banner).toHaveTextContent("älter als 35 Tage");
    expect(screen.getByText("Letzte Sicherung").nextElementSibling).toHaveTextContent(
      /17\.10\.2026, \d\d:31 Uhr/,
    );
    expect(screen.getByText("Letzter Lauf").nextElementSibling).toHaveTextContent("erfolgreich");
  });

  it("shows no backup banner when all is fine or backups are off", async () => {
    let answered = 0;
    fakeApi({
      "GET /system/info": () => systemInfo(true, "1.2.3"),
      "GET /system/backup": () => {
        answered += 1;
        return Response.json({ state: "off", warnings: [] });
      },
    });
    renderAt("/mehr");
    await waitFor(() => expect(answered).toBeGreaterThan(0));
    expect(await screen.findAllByText("Version 1.2.3")).not.toHaveLength(0);
    expect(screen.queryByRole("region", { name: "Datensicherung prüfen" })).not.toBeInTheDocument();
    expect(screen.queryByText("Datensicherung")).not.toBeInTheDocument();
  });

  it("shows a not-found page for unknown paths", () => {
    renderAt("/gibt-es-nicht");
    expect(
      screen.getByRole("heading", { level: 1, name: "Seite nicht gefunden" }),
    ).toBeInTheDocument();
  });
});

describe("App shell with capture off (WP-53)", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("has no capture button in the sidebar and no FAB, and four tabs on the phone", async () => {
    fakeApi({
      "GET /system/info": () => systemInfo(false),
      "GET /accounts": () => Response.json(ACCOUNTS),
      "GET /categories": () => Response.json(TREES),
      "GET /bookings": () => Response.json({ items: [] }),
    });
    renderAt("/buchungen");
    expect(await screen.findByText("Version test")).toBeInTheDocument();
    expect(
      within(sidebar()).queryByRole("button", { name: "Buchung erfassen" }),
    ).not.toBeInTheDocument();
    expect(within(bottomBar()).queryByRole("button")).not.toBeInTheDocument();
    expect(within(bottomBar()).getAllByRole("link")).toHaveLength(4);
    expect(bottomBar()).toHaveClass("app-bottomnav--no-fab");
  });
});
