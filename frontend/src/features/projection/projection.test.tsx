import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { ACCOUNTS, fakeApi, requestsTo } from "../../test/fakeApi";
import { ACCOUNT_PROJECTION, FLAT_PROJECTION, TOTAL_PROJECTION } from "./fixtures";
import type { Projection } from "./model";

function LocationProbe() {
  const current = useLocation();
  return <output data-testid="location">{`${current.pathname}${current.search}`}</output>;
}
const location = () => screen.getByTestId("location").textContent;

function renderAt(path: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <App />
        <LocationProbe />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

/** Desktop layout: every media query matches. */
function wide() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

function projectionApi(respond: (url: URL) => Projection) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /projection": (_, url) => Response.json(respond(url)),
  });
}

const query = (request: Request) => Object.fromEntries(new URL(request.url).searchParams);

afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("projection page", () => {
  it("shows summary, warning, chart and the months of one account", async () => {
    wide();
    const api = projectionApi(() => ACCOUNT_PROJECTION);
    renderAt("/prognose?ansicht=konto-1&monate=6");

    const summary = await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(within(summary).getByText("HEUTE · 18.11.2026")).toBeInTheDocument();
    expect(within(summary).getByText("IN 6 MONATEN · 30.04.2027")).toBeInTheDocument();
    expect(within(summary).getByText("−250,00 €")).toHaveClass("app-prj-negative");
    expect(within(summary).getByText("am 26.03.2027")).toBeInTheDocument();
    expect(
      within(summary).getByText(/Ø Mai–Okt 2026, Buchungen ohne Dauerauftrag/),
    ).toBeInTheDocument();
    expect(
      within(summary).getByRole("checkbox", { name: "Variable Ausgaben (Ø) einrechnen" }),
    ).toBeChecked();

    const warning = screen.getByRole("alert");
    expect(warning).toHaveTextContent("1 Ausführung nicht gebucht, nicht eingerechnet");
    expect(warning).toHaveTextContent(
      "Streaming, 15.11.2026, 12,99 €: Die Kategorie „Zeitschrift“ ist archiviert.",
    );
    expect(within(warning).getByRole("link", { name: "Streaming" })).toHaveAttribute(
      "href",
      "/dauerauftraege/7",
    );

    const table = screen.getByRole("table", { name: "Monate" });
    const rows = within(table).getAllByRole("row");
    expect(rows).toHaveLength(7);
    expect(rows[1]).toHaveTextContent("Nov 2026 ab 19.11.");
    expect(rows[2]).toHaveTextContent("Dez 2026+2.500,00 €−2.300,00 €1.100,00 €200,00 € 26.12.");
    // a negative lowest balance is highlighted in the table and in the chart
    expect(within(rows[5]!).getByText("−40,00 €")).toHaveClass("app-prj-negative");
    expect(within(rows[5]!).getByText("−250,00 €")).toHaveClass("app-prj-negative");
    expect(rows[5]).toHaveClass("app-prj-row--negative");
    expect(screen.getAllByTestId("negative-marker")).toHaveLength(1);
    expect(screen.getByText(/Der Saldo fällt unter 0/)).toBeInTheDocument();

    expect(query(requestsTo(api, "GET", "/projection")[0]!)).toEqual({ account: "1", months: "6" });
  });

  it("switches the horizon and the variable spending through the URL", async () => {
    wide();
    const api = projectionApi(() => ACCOUNT_PROJECTION);
    const user = userEvent.setup();
    renderAt("/prognose?ansicht=konto-1");
    await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(query(requestsTo(api, "GET", "/projection")[0]!)).toMatchObject({ months: "12" });

    await user.click(screen.getByRole("button", { name: "2 J" }));
    await waitFor(() =>
      expect(query(requestsTo(api, "GET", "/projection").at(-1)!)).toMatchObject({ months: "24" }),
    );
    expect(location()).toContain("monate=24");
    expect(screen.getByRole("button", { name: "2 J" })).toHaveAttribute("aria-pressed", "true");

    await user.click(screen.getByRole("checkbox", { name: "Variable Ausgaben (Ø) einrechnen" }));
    await waitFor(() =>
      expect(query(requestsTo(api, "GET", "/projection").at(-1)!)).toMatchObject({
        months: "24",
        variable: "false",
      }),
    );
    expect(location()).toContain("variabel=aus");
  });

  it("shows the hint for an account without standing orders", async () => {
    wide();
    projectionApi(() => FLAT_PROJECTION);
    renderAt("/prognose?ansicht=konto-3");

    const hint = await screen.findByText("Keine Daueraufträge für dieses Konto");
    expect(hint.closest("[role=status]")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Daueraufträge anlegen" })).toHaveAttribute(
      "href",
      "/dauerauftraege",
    );
    expect(screen.getByText(/Noch keine Buchungen ohne Dauerauftrag/)).toBeInTheDocument();
    expect(screen.queryByTestId("negative-marker")).not.toBeInTheDocument();
  });

  it("shows Gesamtvermögen by default with Liquide, Depots and the included accounts", async () => {
    wide();
    const api = projectionApi(() => TOTAL_PROJECTION);
    const user = userEvent.setup();
    renderAt("/prognose");

    const table = await screen.findByRole("table", { name: "Monate" });
    expect(query(requestsTo(api, "GET", "/projection")[0]!)).toEqual({
      group: "total",
      scope: "private",
      months: "12",
    });
    expect(within(table).getByRole("columnheader", { name: "Liquide" })).toBeInTheDocument();
    expect(within(table).getByRole("columnheader", { name: "Depots" })).toBeInTheDocument();
    expect(within(table).getAllByRole("row")[1]).toHaveTextContent(
      "6.000,00 €4.300,00 €10.200,00 €",
    );
    expect(screen.getByRole("combobox", { name: "Ansicht" })).toHaveValue("gesamt");
    expect(screen.getByText(/Überträge zwischen ihnen heben sich auf/)).toBeInTheDocument();
    expect(screen.getByText("Girokonto −812,40 € · Tagesgeld −140,00 €")).toBeInTheDocument();
    expect(
      screen.getByText(/Depots mit gebuchtem Saldo, ohne Kursentwicklung/),
    ).toBeInTheDocument();

    const included = screen.getByRole("complementary", { name: "Enthaltene Konten" });
    expect(within(included).getByRole("link", { name: "↳ Tagesgeld" })).toHaveAttribute(
      "href",
      "/prognose?ansicht=konto-2&monate=12",
    );

    await user.click(screen.getByRole("button", { name: "Geschäftlich" }));
    await waitFor(() =>
      expect(query(requestsTo(api, "GET", "/projection").at(-1)!)).toMatchObject({
        group: "total",
        scope: "business",
      }),
    );
    expect(location()).toContain("bereich=geschaeftlich");
  });

  it("lists the months as rows on the phone", async () => {
    projectionApi(() => ACCOUNT_PROJECTION);
    renderAt("/prognose?ansicht=konto-1&monate=6");

    expect(await screen.findByText("tief −40,00 € am 26.03.")).toHaveClass("app-prj-negative");
    expect(screen.queryByRole("table", { name: "Monate" })).not.toBeInTheDocument();
  });

  it("shows the server's message for a closed account", async () => {
    wide();
    fakeApi({
      "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
      "GET /accounts": () => Response.json(ACCOUNTS),
      "GET /projection": () =>
        Response.json(
          {
            type: "/problems/validation",
            title: "Ungültige Anfrage",
            status: 400,
            code: "VALIDATION",
            detail:
              "Das Konto „Altkonto“ ist geschlossen. Eine Prognose gibt es nur für offene Konten.",
          },
          { status: 400, headers: { "Content-Type": "application/problem+json" } },
        ),
    });
    renderAt("/prognose?ansicht=konto-4");

    expect(await screen.findByText(/ist geschlossen/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Zum Gesamtvermögen" })).toBeInTheDocument();
  });
});

describe("financing assumption (WP-42)", () => {
  it("marks months with an assumed follow-up rate and links to the financings", async () => {
    wide();
    projectionApi(() => ({
      ...ACCOUNT_PROJECTION,
      months: ACCOUNT_PROJECTION.months.map((m, index) =>
        index >= 3 ? { ...m, assumed: true } : m,
      ),
    }));
    renderAt("/prognose?ansicht=konto-1&monate=6");

    const table = await screen.findByRole("table", { name: "Monate" });
    const rows = within(table).getAllByRole("row");
    expect(within(rows[3]!).queryByText("Annahme")).not.toBeInTheDocument();
    expect(within(rows[4]!).getByText("Annahme")).toBeInTheDocument();
    const first = ACCOUNT_PROJECTION.months[3]!;
    const hint = screen.getByText(/mit angenommenem Anschlusszins/);
    expect(hint).toHaveTextContent(
      `ab ${String(first.month).padStart(2, "0")}/${first.year} mit angenommenem Anschlusszins`,
    );
    expect(within(hint).getByRole("link", { name: "Finanzierungen" })).toHaveAttribute(
      "href",
      "/finanzierungen",
    );
  });
});
