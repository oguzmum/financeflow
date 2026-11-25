import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { ACCOUNTS, fakeApi, requestsTo } from "../../test/fakeApi";
import { ACCOUNT_HISTORY, CORRECTED_HISTORY, EMPTY_HISTORY, TOTAL_HISTORY } from "./fixtures";
import type { BalanceHistory } from "./model";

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

/** Desktop (every media query matches) or phone (none does). */
function viewport(wide: boolean) {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: wide,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

function historyApi(respond: (url: URL) => BalanceHistory) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /balance-history": (_, url) => Response.json(respond(url)),
  });
}

const query = (request: Request) => Object.fromEntries(new URL(request.url).searchParams);

afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("balance history page", () => {
  it("shows summary, chart and the months of one account, newest first", async () => {
    viewport(true);
    const api = historyApi(() => ACCOUNT_HISTORY);
    renderAt("/kontostaende?ansicht=konto-1");

    const summary = await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(within(summary).getByText("HEUTE · 18.11.2026")).toBeInTheDocument();
    expect(within(summary).getByText("VERÄNDERUNG SEIT 31.07.2026")).toBeInTheDocument();
    expect(within(summary).getByText("+2.059,50 €")).toBeInTheDocument();
    expect(within(summary).getByText("von 1.000,00 €")).toBeInTheDocument();
    expect(within(summary).getByText("4.227,55 €")).toBeInTheDocument();
    expect(within(summary).getByText("Okt 2026")).toBeInTheDocument();
    expect(within(summary).getByText("−112,35 €")).toHaveClass("app-prj-negative");
    expect(within(summary).getByText("Aug 2026")).toBeInTheDocument();

    const table = screen.getByRole("table", { name: "Monate" });
    expect(within(table).queryByText("Korrekturen")).not.toBeInTheDocument();
    const rows = within(table).getAllByRole("row");
    expect(rows).toHaveLength(5);
    expect(rows[1]).toHaveTextContent("Nov 2026 laufend bis 18.11.");
    expect(rows[2]).toHaveTextContent("Okt 2026+5.270,00 €−2.230,10 €4.227,55 €+3.039,90 €");
    // a negative month end is highlighted in the table and in the chart
    expect(rows[4]).toHaveClass("app-prj-row--negative");
    expect(within(rows[4]!).getByText("−112,35 €")).toHaveClass("app-prj-negative");
    expect(screen.getAllByTestId("negative-marker")).toHaveLength(1);
    expect(screen.getByText(/Der Saldo lag unter 0/)).toBeInTheDocument();
    expect(screen.queryByText(/ohne Kursentwicklung/)).not.toBeInTheDocument();

    expect(query(requestsTo(api, "GET", "/balance-history")[0]!)).toEqual({
      account: "1",
      range: "12m",
    });
  });

  it("shows the Korrekturen column only when the range has corrections", async () => {
    viewport(true);
    historyApi(() => CORRECTED_HISTORY);
    renderAt("/kontostaende?ansicht=konto-1");

    const table = await screen.findByRole("table", { name: "Monate" });
    expect(within(table).getByRole("columnheader", { name: "Korrekturen" })).toBeInTheDocument();
    const september = within(table).getAllByRole("row")[3]!;
    expect(within(september).getByText("−23,40 €")).toHaveClass("app-prj-negative");
  });

  it("switches the range through the URL", async () => {
    viewport(true);
    const api = historyApi(() => ACCOUNT_HISTORY);
    const user = userEvent.setup();
    renderAt("/kontostaende?ansicht=konto-1");
    await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(screen.getByRole("button", { name: "12 Monate" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );

    await user.click(screen.getByRole("button", { name: "5 Jahre" }));
    await waitFor(() =>
      expect(query(requestsTo(api, "GET", "/balance-history").at(-1)!)).toMatchObject({
        range: "5y",
      }),
    );
    expect(location()).toContain("zeitraum=5j");

    await user.click(screen.getByRole("button", { name: "Alles" }));
    await waitFor(() =>
      expect(query(requestsTo(api, "GET", "/balance-history").at(-1)!)).toMatchObject({
        range: "all",
      }),
    );
    expect(location()).toContain("zeitraum=alles");
  });

  it("shows Gesamtvermögen with Liquide and Depots and the brokerage hint", async () => {
    viewport(true);
    const api = historyApi(() => TOTAL_HISTORY);
    renderAt("/kontostaende");

    const summary = await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(
      within(summary).getByText("Liquide 12.000,00 € · Depots 8.500,00 €"),
    ).toBeInTheDocument();
    const table = screen.getByRole("table", { name: "Monate" });
    expect(within(table).getByRole("columnheader", { name: "Liquide" })).toBeInTheDocument();
    expect(
      within(table).getByRole("columnheader", { name: "Gesamt Monatsende" }),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Depots mit gebuchtem Saldo, ohne Kursentwicklung."),
    ).toBeInTheDocument();
    expect(screen.getByText(/Geschlossene Konten zählen/)).toBeInTheDocument();
    expect(query(requestsTo(api, "GET", "/balance-history")[0]!)).toEqual({
      group: "total",
      scope: "private",
      range: "12m",
    });

    // the picker offers the closed accounts too
    const picker = screen.getByRole("combobox", { name: "Ansicht" });
    expect(
      within(picker).getByRole("option", { name: "Altkonto (bis 01/2024)" }),
    ).toBeInTheDocument();
  });

  it("shows a hint for an account without bookings", async () => {
    viewport(true);
    historyApi(() => EMPTY_HISTORY);
    renderAt("/kontostaende?ansicht=konto-3");

    const hint = await screen.findByText("Noch keine Buchungen auf diesem Konto");
    expect(hint.closest("[role=status]")).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("shows rows on the phone", async () => {
    viewport(false);
    historyApi(() => ACCOUNT_HISTORY);
    renderAt("/kontostaende?ansicht=konto-1");

    await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(screen.getByText("+45,90 € · −1.213,95 € · bis 18.11.")).toBeInTheDocument();
  });
});
