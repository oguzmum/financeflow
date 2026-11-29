import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { CompoundInterest, SavingsPlan } from "../../api/types";
import { ACCOUNTS, TREES, fakeApi, requestsTo } from "../../test/fakeApi";

function LocationProbe() {
  const current = useLocation();
  return <output data-testid="location">{`${current.pathname}${current.search}`}</output>;
}
const search = () => new URLSearchParams(screen.getByTestId("location").textContent!.split("?")[1]);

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

function wide() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

/** Fictional plan (public repo): three ETFs at 100 %, rate from two standing orders. */
const PLAN: SavingsPlan = {
  etfs: [
    {
      id: 1,
      name: "Welt-ETF",
      isin: "IE00B4L5Y983",
      status: "held",
      targetPermille: 700,
      linkedPositions: 0,
    },
    { id: 2, name: "Schwellenländer-ETF", status: "held", targetPermille: 175, linkedPositions: 0 },
    { id: 3, name: "Small-Cap-ETF", status: "planned", targetPermille: 125, linkedPositions: 0 },
  ],
  sumPermille: 1000,
  savingsRateDefault: 50000,
  savingsRateSources: [
    { standingOrderId: 1, name: "Sparplan", amount: 40000 },
    { standingOrderId: 2, name: "Extra", amount: 10000 },
  ],
  ignoredNonMonthlyOrders: 1,
  startCapitalDefault: 1840000,
};

const EMPTY: SavingsPlan = {
  etfs: [],
  sumPermille: 0,
  savingsRateSources: [],
  ignoredNonMonthlyOrders: 0,
  startCapitalDefault: 0,
};

/** A fake compound answer: end value = paid in × 2 for every horizon, so numbers are easy to find. */
function compound(url: URL): CompoundInterest {
  const start = Number(url.searchParams.get("start"));
  const rates = url.searchParams
    .getAll("rates")
    .flatMap((r) => r.split(","))
    .map(Number);
  const value = (rate: number, years: number) => {
    const paidIn = start + rate * 12 * years;
    return { years, endValue: paidIn * 2, paidIn, gain: paidIn };
  };
  return {
    start,
    returnPermille: Number(url.searchParams.get("return")),
    results: rates.map((rate) => ({
      rate,
      horizons: [3, 5, 10, 15, 30, 40].map((years) => value(rate, years)),
      yearly: Array.from({ length: 41 }, (_, years) => value(rate, years)),
    })),
  };
}

function planApi(plan: SavingsPlan, extra: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /categories": () => Response.json(TREES),
    "GET /savings-plan": () => Response.json(plan),
    "GET /savings-plan/allocation": (_, url) => {
      const rate = Number(url.searchParams.get("rate"));
      const amounts = rate === 50000 ? [35000, 8800, 6200] : [rate, 0, 0];
      return Response.json({
        rate,
        sum: rate,
        items: plan.etfs.map((etf, i) => ({
          etfId: etf.id,
          name: etf.name,
          targetPermille: etf.targetPermille,
          amount: amounts[i],
        })),
      });
    },
    "GET /savings-plan/compound": (_, url) => Response.json(compound(url)),
    ...extra,
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

const main = () => screen.getByRole("main");

describe("savings plan page", () => {
  it("shows the list with € per month, the rate's source and the comparison per horizon on phones", async () => {
    planApi(PLAN);
    renderAt("/sparplan");

    const list = await screen.findByRole("list", { name: "ETF-Aufteilung" });
    expect(await within(list).findByText("350,00 €")).toBeInTheDocument();
    expect(within(list).getByText("88,00 €")).toBeInTheDocument();
    expect(screen.getByLabelText("Monatliche Sparrate")).toHaveValue("500,00");
    expect(
      screen.getByText("aus 2 Daueraufträgen aufs Depot (400,00 € + 100,00 €)", { exact: false }),
    ).toBeInTheDocument();
    expect(
      screen.getByText("1 nicht-monatlicher Dauerauftrag aufs Depot nicht eingerechnet"),
    ).toBeInTheDocument();
    expect(screen.getByRole("img", { name: /Ziel-Aufteilung: Welt-ETF 70,0/ })).toBeInTheDocument();

    // phone: one group per horizon, no table
    const tenYears = await screen.findByRole("region", { name: "10 Jahre" });
    expect(within(tenYears).getByText("500 € / Monat")).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(
      screen.getByText(
        "Annahme: konstante Rendite, Einzahlung am Monatsende, ohne Steuern, Kosten und Inflation.",
      ),
    ).toBeInTheDocument();
  });

  it("shows tables on wide screens", async () => {
    wide();
    planApi(PLAN);
    renderAt("/sparplan");

    const etfs = await screen.findByRole("table", { name: "ETF-Aufteilung" });
    expect(await within(etfs).findByText("350,00 €")).toBeInTheDocument();
    expect(within(etfs).getByText("IE00B4L5Y983")).toBeInTheDocument();
    const comparison = await screen.findByRole("table", { name: "Zinseszins nach Laufzeit" });
    // 3 years: 18.400 + 36 × 500 = 36.400 paid in, end value 72.800 in the fake
    expect(within(comparison).getByText("72.800,00 €")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sparplan" })).toHaveAttribute("aria-current", "page");
  });

  it("keeps rate and return in the URL", async () => {
    const user = userEvent.setup();
    planApi(PLAN);
    renderAt("/sparplan");

    const rate = await screen.findByLabelText("Monatliche Sparrate");
    await user.clear(rate);
    await user.type(rate, "600");
    expect(search().get("sparrate")).toBe("60000");
    await user.click(screen.getByRole("button", { name: "zurücksetzen" }));
    expect(search().get("sparrate")).toBeNull();
    expect(rate).toHaveValue("500,00");

    const ret = screen.getByLabelText("Rendite p.a.");
    await user.clear(ret);
    await user.type(ret, "5,5");
    expect(search().get("rendite")).toBe("55");
    await user.type(ret, "9"); // "5,59": two decimals
    expect(screen.getByText(/−10,0 bis 20,0 % mit/)).toBeInTheDocument();
    expect(search().get("rendite")).toBe("55");
  });

  it("adds and removes compared rates in the URL", async () => {
    const user = userEvent.setup();
    const api = planApi(PLAN);
    renderAt("/sparplan");

    await screen.findByLabelText("Monatliche Sparrate");
    expect(screen.queryByRole("button", { name: /entfernen/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Rate hinzufügen" }));
    await user.type(screen.getByLabelText("Neue Rate"), "750");
    await user.click(screen.getByRole("button", { name: "Hinzufügen" }));
    expect(search().get("raten")).toBe("50000,75000");
    await waitFor(() =>
      expect(
        requestsTo(api, "GET", "/savings-plan/compound").some(
          (r) => new URL(r.url).searchParams.getAll("rates").join(",") === "50000,75000",
        ),
      ).toBe(true),
    );
    await user.click(screen.getByRole("button", { name: /^Rate 750\s€ entfernen$/ }));
    expect(search().get("raten")).toBe("50000");
  });

  it("allows at most four rates and reads them from the URL", async () => {
    planApi(PLAN);
    renderAt("/sparplan?raten=10000,20000,30000,40000&rendite=-50");

    expect(await screen.findByText("400 €")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rate hinzufügen" })).not.toBeInTheDocument();
    expect(screen.getByLabelText("Rendite p.a.")).toHaveValue("−5,0");
  });

  it("edits the list: sum footer, save only at 100 %, whole list sent", async () => {
    const user = userEvent.setup();
    const api = planApi(PLAN, {
      "PUT /savings-plan": async (request) => {
        const body = (await request.clone().json()) as { etfs: SavingsPlan["etfs"] };
        return Response.json({ ...PLAN, etfs: body.etfs.map((e, i) => ({ ...e, id: i + 1 })) });
      },
    });
    renderAt("/sparplan");

    await user.click(await within(main()).findByRole("button", { name: /Aufteilung bearbeiten/ }));
    const small = screen.getByLabelText("Ziel Small-Cap-ETF in Prozent");
    await user.clear(small);
    await user.type(small, "7,5");
    const sum = screen.getByRole("status", { name: "Summe der Anteile" });
    expect(sum).toHaveTextContent("Summe 95,0");
    expect(sum).toHaveTextContent("noch 5,0 % offen");
    expect(screen.getByRole("button", { name: "Speichern" })).toBeDisabled();

    await user.clear(small);
    await user.type(small, "17,5");
    expect(sum).toHaveTextContent("5,0 % zu viel");
    expect(screen.getByRole("button", { name: "Speichern" })).toBeDisabled();

    await user.clear(small);
    await user.type(small, "12,5");
    await user.click(screen.getByRole("button", { name: "Small-Cap-ETF nach oben" }));
    expect(screen.getByRole("button", { name: "Speichern" })).toBeEnabled();
    await user.click(screen.getByRole("button", { name: "Speichern" }));

    await waitFor(() => expect(requestsTo(api, "PUT", "/savings-plan")).toHaveLength(1));
    const [put] = requestsTo(api, "PUT", "/savings-plan");
    const body = (await put!.json()) as { etfs: { id?: number; name: string }[] };
    expect(body.etfs.map((e) => e.name)).toEqual([
      "Welt-ETF",
      "Small-Cap-ETF",
      "Schwellenländer-ETF",
    ]);
    expect(body.etfs[1]!.id).toBe(3);
    expect(
      await screen.findByRole("button", { name: /Aufteilung bearbeiten/ }),
    ).toBeInTheDocument();
  });

  it("shows the empty state, and the calculator still works without a list", async () => {
    const user = userEvent.setup();
    planApi(EMPTY);
    renderAt("/sparplan");

    expect(await screen.findByText("Noch keine ETFs im Sparplan.")).toBeInTheDocument();
    expect(
      screen.getByText("kein monatlicher Dauerauftrag aufs Depot", { exact: false }),
    ).toBeInTheDocument();
    expect(screen.getByText("Füge eine monatliche Rate hinzu, um zu rechnen.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Rate hinzufügen" }));
    await user.type(screen.getByLabelText("Neue Rate"), "100");
    await user.click(screen.getByRole("button", { name: "Hinzufügen" }));
    expect(await screen.findByRole("region", { name: "40 Jahre" })).toBeInTheDocument();

    await user.click(within(main()).getByRole("button", { name: "ETF hinzufügen" }));
    expect(screen.getByRole("list", { name: "ETFs bearbeiten" }).children).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Speichern" })).toBeDisabled();
  });

  it("is reached through Mehr on phones", async () => {
    planApi(PLAN);
    renderAt("/mehr");
    expect(within(main()).getByRole("link", { name: "Sparplan" })).toHaveAttribute(
      "href",
      "/sparplan",
    );
  });
});
