import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "./App";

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
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => Response.json({ name: "FinanceFlow", version: "1.2.3" })),
    );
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
    expect(within(main).getByRole("link", { name: "Migration" })).toHaveAttribute(
      "href",
      "/migration",
    );
  });

  it("opens and closes the capture sheet from the FAB", async () => {
    renderAt("/");
    await userEvent.click(within(bottomBar()).getByRole("button", { name: "Buchung erfassen" }));
    const sheet = screen.getByRole("dialog", { name: "Buchung erfassen" });
    expect(within(sheet).getByText(/WP-37/)).toBeInTheDocument();
    await userEvent.click(within(sheet).getByRole("button", { name: "Schließen" }));
    expect(screen.queryByText(/WP-37/)).not.toBeInTheDocument();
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

  it("shows a not-found page for unknown paths", () => {
    renderAt("/gibt-es-nicht");
    expect(
      screen.getByRole("heading", { level: 1, name: "Seite nicht gefunden" }),
    ).toBeInTheDocument();
  });
});
