import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { Account } from "../../api/types";
import { ACCOUNTS, fakeApi, requestsTo } from "../../test/fakeApi";
import { ACCOUNT_HISTORY } from "../balances/fixtures";
import type { BalanceHistory } from "../balances/model";
import type { HoldingValuation, HoldingValuationDraft, Portfolio, PortfolioDepot } from "./model";

/** Fictional depot data (public repo). */
const DEPOT_ACCOUNT: Account = {
  id: 7,
  name: "Depot",
  kind: "brokerage",
  scope: "private",
  balance: 1000000,
};

const LATEST: HoldingValuation = {
  id: 31,
  accountId: 7,
  date: "2026-10-31",
  cash: 2500,
  marketValue: 1102500,
  bookedBalance: 1000000,
  gain: 102500,
  gainPermille: 103,
  previousDate: "2026-09-30",
  lines: [
    {
      positionId: 1,
      name: "Welt-ETF",
      isin: "IE00B4L5Y983",
      savingsPlanEtfId: 1,
      archived: false,
      value: 800000,
      units: 80.5,
      pricePerUnit: 99.3789,
      sharePermille: 726,
      change: 20000,
      changePermille: 26,
      status: "held",
    },
    {
      positionId: 2,
      name: "Anleihen-ETF",
      archived: false,
      value: 300000,
      sharePermille: 272,
      status: "new",
    },
  ],
};

const OLDER: HoldingValuation = {
  ...LATEST,
  id: 30,
  date: "2026-09-30",
  marketValue: 780000,
  bookedBalance: 750000,
  gain: 30000,
  gainPermille: 40,
  previousDate: undefined,
  note: "Erster Stand",
};

const DEPOT: PortfolioDepot = {
  account: { id: 7, name: "Depot" },
  bookedBalance: 1050000,
  marketValue: 1152500,
  basis: "valuation",
  asOf: "2026-10-31",
  carriedForward: true,
  flowsSinceValuation: 50000,
  gain: 102500,
  gainPermille: 98,
  valuationCount: 2,
  positions: [
    { id: 1, name: "Welt-ETF", isin: "IE00B4L5Y983", savingsPlanEtfId: 1, archived: false },
    { id: 2, name: "Anleihen-ETF", archived: false },
  ],
  latest: LATEST,
};

const FRESH: PortfolioDepot = {
  account: { id: 7, name: "Depot" },
  bookedBalance: 1000000,
  marketValue: 1000000,
  basis: "booked",
  carriedForward: false,
  flowsSinceValuation: 0,
  gain: 0,
  valuationCount: 0,
  positions: [],
};

const HISTORY: BalanceHistory = {
  ...ACCOUNT_HISTORY,
  account: { id: 7, name: "Depot" },
  accounts: [{ account: { id: 7, name: "Depot" }, kind: "brokerage" }],
  hasMarketValue: true,
  openingMarketValue: 100000,
  months: ACCOUNT_HISTORY.months.map((m, i) => ({
    ...m,
    marketValue: m.endBalance + 1000 * i,
    valuationDate: "2026-09-30",
    carriedForward: i > 1,
  })),
};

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

function wide() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

function depotApi(depot: PortfolioDepot, valuations: HoldingValuation[], extra = {}) {
  const portfolio: Portfolio = { scope: "private", depots: [depot] };
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json([...ACCOUNTS, DEPOT_ACCOUNT]),
    "GET /portfolio": () => Response.json(portfolio),
    "GET /portfolio/accounts/7/valuations": () => Response.json(valuations),
    "GET /balance-history": () => Response.json(HISTORY),
    "GET /savings-plan": () =>
      Response.json({
        etfs: [],
        sumPermille: 0,
        savingsRateSources: [],
        ignoredNonMonthlyOrders: 0,
        startCapitalDefault: 0,
      }),
    ...extra,
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

const main = () => screen.getByRole("main");

describe("depot page", () => {
  it("shows market value, gain, positions of the latest valuation and the valuations", async () => {
    wide();
    depotApi(DEPOT, [LATEST, OLDER]);
    renderAt("/depot");

    const head = await screen.findByRole("region", { name: "Kurswert" });
    expect(within(head).getByText("11.525,00 €")).toBeInTheDocument();
    expect(
      within(head).getByText(/fortgeschrieben seit 31\.10\. \(\+500,00\s€ Einzahlungen\)/),
    ).toBeInTheDocument();
    expect(within(head).getByText("10.500,00 €")).toBeInTheDocument();
    expect(within(head).getByText("+9,8 %", { exact: false })).toBeInTheDocument();

    const table = screen.getByRole("table", { name: "Positionen" });
    const world = within(table).getByText("Welt-ETF").closest("tr")!;
    expect(within(world).getByText("80,5")).toBeInTheDocument();
    expect(within(world).getByText("99,3789 €")).toBeInTheDocument();
    expect(within(world).getByText("72,6 %")).toBeInTheDocument();
    expect(within(world).getByText("Sparplan")).toBeInTheDocument();
    expect(within(world).getByText("+2,6 %", { exact: false })).toBeInTheDocument();
    expect(
      within(within(table).getByText("Anleihen-ETF").closest("tr")!).getByText("neu"),
    ).toBeInTheDocument();
    expect(within(table).getByText("Cash im Depot")).toBeInTheDocument();
    expect(screen.getByText("Veränderung seit 30.09.2026")).toBeInTheDocument();

    const list = await screen.findByRole("list", { name: "Stichtage" });
    expect(within(list).getAllByRole("listitem")).toHaveLength(2);
    expect(within(list).getByText(/Erster Stand/)).toBeInTheDocument();
    expect(screen.getByText(/Kurswerte von Hand erfasst/)).toBeInTheDocument();
    expect(await screen.findByTestId("booked-line")).toBeInTheDocument();
    expect(within(main()).queryByText("Bereich")).not.toBeInTheDocument();
  });

  it("deletes a valuation after confirming with date and value", async () => {
    wide();
    const confirm = vi.fn(() => true);
    vi.stubGlobal("confirm", confirm);
    const api = depotApi(DEPOT, [LATEST, OLDER], {
      "DELETE /portfolio/valuations/30": () => new Response(null, { status: 204 }),
    });
    renderAt("/depot");

    await userEvent.click(
      await screen.findByRole("button", { name: "Stichtag 30.09.2026 löschen" }),
    );
    expect(confirm).toHaveBeenCalledWith(
      expect.stringContaining("Stichtag vom 30.09.2026 (7.800,00"),
    );
    await waitFor(() =>
      expect(requestsTo(api, "DELETE", "/portfolio/valuations/30")).toHaveLength(1),
    );
    expect(await screen.findByText("Stichtag vom 30.09.2026 gelöscht.")).toBeInTheDocument();
  });

  it("captures the first valuation with a new position", async () => {
    wide();
    const draft: HoldingValuationDraft = {
      accountId: 7,
      date: "2026-10-31",
      bookedBalance: 1000000,
      cash: 0,
      lines: [],
    };
    const api = depotApi(FRESH, [], {
      "GET /portfolio/accounts/7/valuations/draft": (_: Request, url: URL) =>
        Response.json({ ...draft, date: url.searchParams.get("date") }),
      "POST /portfolio/accounts/7/valuations": () =>
        Response.json({ ...LATEST, id: 40 }, { status: 201 }),
    });
    renderAt("/depot");

    expect(
      await screen.findByText(
        "Noch kein Stichtag erfasst – der Kurswert ist bis dahin der eingezahlte Betrag",
      ),
    ).toBeInTheDocument();
    expect(screen.getByText("noch kein Stichtag – eingezahlter Betrag")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Ersten Stichtag erfassen" }));

    const form = await screen.findByRole("dialog", { name: /Stichtag erfassen/ });
    await within(form).findByText(/Noch keine Positionen/);
    await userEvent.click(within(form).getByRole("button", { name: "Position hinzufügen" }));
    await userEvent.type(within(form).getByLabelText("Name"), "Welt-ETF");
    await userEvent.type(within(form).getByLabelText(/^Wert /), "10.500,00");
    await userEvent.type(within(form).getByLabelText("Stück (optional)"), "12,5");
    expect(within(form).getByText("10.500,00 €")).toBeInTheDocument();
    expect(within(form).getByText("+500,00 €")).toBeInTheDocument();
    await userEvent.click(within(form).getByRole("button", { name: "Stichtag speichern" }));

    await waitFor(() =>
      expect(requestsTo(api, "POST", "/portfolio/accounts/7/valuations")).toHaveLength(1),
    );
    const [request] = requestsTo(api, "POST", "/portfolio/accounts/7/valuations");
    const body = (await request!.json()) as { date: string; cash: number; lines: unknown[] };
    expect(body.cash).toBe(0);
    expect(body.date).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(body.lines).toEqual([{ name: "Welt-ETF", value: 1050000, units: 12.5 }]);
  });

  it("is listed in the navigation above Sparplan", async () => {
    wide();
    depotApi(DEPOT, [LATEST]);
    renderAt("/depot");
    const links = await screen.findAllByRole("link", { name: "Depot" });
    expect(links.length).toBeGreaterThan(0);
  });
});

describe("balance history with market values", () => {
  it("shows the market value column, the carried-forward months and the hint", async () => {
    wide();
    depotApi(DEPOT, []);
    renderAt("/kontostaende?ansicht=konto-7");

    const table = await screen.findByRole("table", { name: "Monate" });
    expect(within(table).getByRole("columnheader", { name: "Kurswert" })).toBeInTheDocument();
    expect(within(table).getAllByText("fortgeschrieben seit 30.09.").length).toBeGreaterThan(0);
    expect(screen.getByText(/laut Stichtagen, dazwischen fortgeschrieben/)).toBeInTheDocument();
    expect(screen.getByTestId("booked-line")).toBeInTheDocument();
  });
});
