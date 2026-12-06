import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { ACCOUNTS, TREES, booking, fakeApi, requestsTo, systemInfo } from "../../test/fakeApi";
import { PERIOD_EXPENSES, PERIOD_STATISTICS } from "./fixtures";
import {
  foldablePeriodMains,
  parseChoice,
  parseStored,
  periodLabel,
  periodLines,
  resolvePeriod,
  storedChoice,
} from "./period";

const params = (query: string) => new URLSearchParams(query);

describe("period choice (WP-54)", () => {
  it("reads year, Gesamt and a range from the URL before the stored choice", () => {
    expect(parseChoice(params("jahr=2024"), "gesamt")).toEqual({ type: "year", year: 2024 });
    expect(parseChoice(params("zeitraum=gesamt"), "2024")).toEqual({ type: "all" });
    expect(parseChoice(params("von=2024&bis=2020"), null)).toEqual({
      type: "range",
      from: 2020,
      to: 2024,
    });
    expect(parseChoice(params(""), "2020-2022")).toEqual({ type: "range", from: 2020, to: 2022 });
    expect(parseChoice(params(""), "2023")).toEqual({ type: "year", year: 2023 });
    expect(parseStored(undefined)).toEqual({ type: "year", year: undefined });
    expect(storedChoice({ type: "range", from: 2020, to: 2022 })).toBe("2020-2022");
  });

  it("resolves Gesamt from the first year with data to the current year", () => {
    expect(resolvePeriod({ type: "all" }, [2027, 2026, 2019], 2026)).toEqual({
      from: 2019,
      to: 2026,
      all: true,
    });
    expect(resolvePeriod({ type: "all" }, [], 2026)).toEqual({ from: 2026, to: 2026, all: true });
    expect(resolvePeriod({ type: "year", year: 2025 }, [2025], 2026)).toBeUndefined();
    expect(periodLabel({ from: 2019, to: 2026, all: true })).toBe("Gesamt 2019–2026");
    expect(periodLabel({ from: 2024, to: 2024, all: false })).toBe("2024");
  });

  it("builds the rows like the matrix, mains folded unless open", () => {
    const folded = periodLines(PERIOD_EXPENSES, new Set());
    expect(folded.map((line) => line.label)).toEqual([
      "Fixkosten",
      "Wohnen",
      "Variable Ausgaben",
      "Lebensmittel",
      "Summe Ausgaben",
    ]);
    expect(foldablePeriodMains(PERIOD_EXPENSES)).toEqual([30]);
    const open = periodLines(PERIOD_EXPENSES, new Set([30]));
    expect(open.map((line) => line.label)).toContain("(ohne Unterkategorie)");
    expect(open.find((line) => line.label === "Supermarkt")?.cell).toEqual({
      categoryId: 31,
      label: "Lebensmittel › Supermarkt",
      group: "variable",
    });
  });
});

// --- pages ------------------------------------------------------------------------------------------------------------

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

function wide() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

function periodApi() {
  return fakeApi({
    "GET /system/info": () => systemInfo(),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /categories": () => Response.json(TREES),
    "GET /reports/years": () => Response.json([2026, 2025]),
    "GET /reports/expense/period": () => Response.json(PERIOD_EXPENSES),
    "GET /statistics/period": () => Response.json(PERIOD_STATISTICS),
    "GET /reports/expense/period/bookings": () =>
      Response.json([booking({ id: 1, amount: 960000, date: "2026-01-01" })]),
    "GET /statistics/trend": () =>
      Response.json({
        kind: "expense",
        scope: "private",
        range: "5y",
        cutoff: "2026-11-18",
        months: [],
        summary: { fullMonths: 0 },
        years: [],
      }),
  });
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 18));
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("overview of a period", () => {
  it("shows sums with Ø, a row per year and the period sum", async () => {
    wide();
    const api = periodApi();
    renderAt("/?zeitraum=gesamt");

    const table = await screen.findByRole("table", {
      name: /Einnahmen, Ausgaben und Ergebnis pro Jahr Gesamt 2025–2026/,
    });
    expect(within(table).getByRole("row", { name: /2026 laufend/ })).toBeInTheDocument();
    expect(within(table).getByRole("row", { name: /Summe Gesamt 2025–2026/ })).toHaveTextContent(
      "60.000,00",
    );
    expect(screen.getByText("Ausgaben Gesamt 2025–2026")).toBeInTheDocument();
    expect(screen.getAllByText(/aus 22 vollen Monaten/).length).toBeGreaterThan(0);
    const [request] = requestsTo(api, "GET", "/statistics/period");
    expect(new URL(request!.url).searchParams.toString()).toBe("scope=private&from=2025&to=2026");
  });
});

describe("matrix of a period", () => {
  it("shows one sum column and drills into the whole period", async () => {
    wide();
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    const api = periodApi();
    renderAt("/ausgaben?von=2025&bis=2026");

    expect(
      await screen.findByRole("heading", { level: 1, name: "Ausgaben 2025–2026" }),
    ).toBeInTheDocument();
    const table = await screen.findByRole("table", { name: "Ausgaben 2025–2026 nach Kategorie" });
    expect(
      within(table)
        .getAllByRole("columnheader")
        .map((h) => h.textContent),
    ).toEqual(["Kategorie", "Summe 2025–2026"]);

    await user.click(within(table).getByRole("button", { name: /^Wohnen, 2025–2026/ }));
    const [request] = requestsTo(api, "GET", "/reports/expense/period/bookings");
    expect(new URL(request!.url).searchParams.toString()).toBe(
      "scope=private&from=2025&to=2026&mainCategoryId=20",
    );
    expect(await screen.findByText(/2025–2026 · Privat/)).toBeInTheDocument();
  });

  it("switches from a year to Gesamt and to a range via the selects", async () => {
    wide();
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    fakeApi({
      "GET /system/info": () => systemInfo(),
      "GET /reports/years": () => Response.json([2026, 2025]),
      "GET /reports/expense/2026": () => new Response(null, { status: 404 }),
      "GET /reports/expense/period": () => Response.json(PERIOD_EXPENSES),
    });
    renderAt("/ausgaben?jahr=2026");

    await user.selectOptions(await screen.findByLabelText("Jahr"), "gesamt");
    expect(location()).toBe("/ausgaben?zeitraum=gesamt");
    expect(
      await screen.findByRole("heading", { level: 1, name: "Ausgaben Gesamt 2025–2026" }),
    ).toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText("Jahr"), "zeitraum");
    expect(location()).toBe("/ausgaben?von=2025&bis=2026");
    await user.selectOptions(screen.getByLabelText("von"), "2026");
    expect(location()).toBe("/ausgaben?von=2026&bis=2026");
    expect(window.localStorage.getItem("ff.reports.year")).toBe("2026-2026");

    await user.selectOptions(screen.getByLabelText("Jahr"), "2025");
    expect(location()).toBe("/ausgaben?jahr=2025");
  });
});

describe("statistics of a period", () => {
  it("compares the years per category and adds a row over the whole period", async () => {
    wide();
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    const api = periodApi();
    renderAt("/statistik?zeitraum=gesamt");

    const table = await screen.findByRole("table", {
      name: "Ausgaben Gesamt 2025–2026 nach Kategorie und Jahr",
    });
    expect(
      within(table)
        .getAllByRole("columnheader")
        .map((h) => h.textContent),
    ).toEqual(["Kategorie", "2025", "2026 *", "Summe"]);
    const rates = screen.getByRole("table", { name: "Sparquote je Jahr Gesamt 2025–2026" });
    expect(within(rates).getByRole("row", { name: /Gesamt 2025–2026/ })).toHaveTextContent(
      "59,3 %",
    );
    expect(screen.getByRole("list", { name: "Anteile Gesamt 2025–2026" })).toBeInTheDocument();

    await user.click(within(table).getByRole("button", { name: /^Wohnen, 2025:/ }));
    const [request] = requestsTo(api, "GET", "/reports/expense/period/bookings");
    expect(new URL(request!.url).searchParams.toString()).toBe(
      "scope=private&from=2025&to=2026&year=2025&mainCategoryId=20",
    );
  });
});
