import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { ACCOUNTS, TREES, fakeApi, requestsTo, systemInfo } from "../../test/fakeApi";
import { EXPENSE_STATS, FIRST_YEAR_STATS, SAVINGS_RATES, TREND } from "./fixtures";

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

function statisticsApi(extra: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /system/info": () => systemInfo(),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /categories": () => Response.json(TREES),
    "GET /reports/years": () => Response.json([2026, 2025]),
    "GET /statistics/year": (_, url) =>
      Response.json({
        ...EXPENSE_STATS,
        kind: url.searchParams.get("kind"),
        scope: url.searchParams.get("scope"),
      }),
    "GET /statistics/trend": () => Response.json(TREND),
    "GET /statistics/savings-rate": () => Response.json(SAVINGS_RATES),
    "GET /reports/expense/2026/bookings": () => Response.json([]),
    "GET /reports/expense/2025/bookings": () => Response.json([]),
    ...extra,
  });
}

const query = (request: Request) => Object.fromEntries(new URL(request.url).searchParams);

afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("statistics page", () => {
  it("shows key figures, the comparison with its cut-off, shares and savings rates", async () => {
    wide();
    const api = statisticsApi();
    renderAt("/statistik?jahr=2026");

    const figures = await screen.findByRole("region", { name: "Kennzahlen" });
    expect(within(figures).getByText("Ø Ausgaben / Monat 2026")).toBeInTheDocument();
    expect(within(figures).getByText("2.457,67 €")).toBeInTheDocument();
    expect(within(figures).getAllByText(/aus 10 vollen Monaten/)).toHaveLength(2);
    expect(within(figures).getByText("+4,2 Pp.")).toHaveClass("ff-amount--income");
    expect(screen.getByText(/2026 bis 18\.11\. gegen 2025 komplett/)).toBeInTheDocument();

    const rates = await screen.findByRole("table", { name: "Sparquote je Jahr" });
    expect(within(rates).getByRole("row", { name: /2026 laufend/ })).toHaveTextContent("23,2 %");
    expect(within(rates).getByRole("row", { name: /2024/ })).toHaveTextContent("–");

    expect(query(requestsTo(api, "GET", "/statistics/year")[0]!)).toEqual({
      kind: "expense",
      scope: "private",
      year: "2026",
    });
    expect(query(requestsTo(api, "GET", "/statistics/trend")[0]!)).toEqual({
      kind: "expense",
      scope: "private",
      category: "all",
      range: "5y",
    });
  });

  it("sorts the comparison by the change and colors less expenses as good", async () => {
    wide();
    statisticsApi();
    renderAt("/statistik?jahr=2026");

    const table = await screen.findByRole("table", { name: /2026 gegen 2025 nach Kategorie/ });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows.map((row) => within(row).getByRole("rowheader").textContent)).toEqual([
      "Freizeitvariabel",
      "Wohnenfix",
      "Bildungvariabel",
      "Fixkosten",
      "Variable Ausgaben",
      "Gesamt",
    ]);
    expect(within(rows[0]!).getByText("−1.272,55 €")).toHaveClass("ff-amount--income");
    expect(within(rows[0]!).getByText("−32,5 %")).toHaveClass("ff-amount--income");
    expect(within(rows[2]!).getByText("neu")).toBeInTheDocument();

    await userEvent.click(within(rows[0]!).getByRole("button", { name: "Freizeit" }));
    expect(within(table).getByRole("rowheader", { name: "Restaurants" })).toBeInTheDocument();
    expect(
      within(table).getByRole("rowheader", { name: "(ohne Unterkategorie)" }),
    ).toBeInTheDocument();
  });

  it("opens the drill-down with the cut-off for the running year and without it for the previous year", async () => {
    wide();
    const user = userEvent.setup();
    const api = statisticsApi();
    renderAt("/statistik?jahr=2026");
    await screen.findByRole("table", { name: /2026 gegen 2025/ });

    await user.click(
      screen.getByRole("button", { name: /^Freizeit, 2026 bis 18\.11\.: 2\.640,15\s€$/ }),
    );
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/reports/expense/2026/bookings")).toHaveLength(1),
    );
    expect(query(requestsTo(api, "GET", "/reports/expense/2026/bookings")[0]!)).toEqual({
      scope: "private",
      mainCategoryId: "50",
      until: "2026-11-18",
    });
    expect(await screen.findByText(/Jahr 2026 bis 18\.11\.2026/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Schließen" }));

    await user.click(screen.getByRole("button", { name: /^Fixkosten, 2025: 12\.579,00\s€$/ }));
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/reports/expense/2025/bookings")).toHaveLength(1),
    );
    expect(query(requestsTo(api, "GET", "/reports/expense/2025/bookings")[0]!)).toEqual({
      scope: "private",
      costType: "fixed",
    });
  });

  it("folds small shares into Übrige and drills into a share and a trend month", async () => {
    wide();
    const user = userEvent.setup();
    const api = statisticsApi();
    renderAt("/statistik?jahr=2026");

    const shares = await screen.findByRole("list", { name: "Anteile 2026" });
    expect(within(shares).queryByRole("button", { name: /Gesundheit/ })).not.toBeInTheDocument();
    const rest = within(shares).getByRole("button", { name: /Übrige \(2\)/ });
    expect(rest).toHaveTextContent("2,8 %");
    await user.click(rest);
    expect(rest).toHaveAttribute("aria-expanded", "true");
    await user.click(within(shares).getByRole("button", { name: /Gesundheit: 1,9 %/ }));
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/reports/expense/2026/bookings")).toHaveLength(1),
    );
    expect(query(requestsTo(api, "GET", "/reports/expense/2026/bookings")[0]!)).toEqual({
      scope: "private",
      mainCategoryId: "80",
      until: "2026-11-18",
    });
    await user.click(screen.getByRole("button", { name: "Schließen" }));

    await user.click(screen.getByRole("button", { name: /^Dezember 2025: 450,00\s€$/ }));
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/reports/expense/2025/bookings")).toHaveLength(1),
    );
    expect(query(requestsTo(api, "GET", "/reports/expense/2025/bookings")[0]!)).toEqual({
      scope: "private",
      month: "12",
    });
  });

  it("asks for the trend of a category and range", async () => {
    wide();
    const user = userEvent.setup();
    const api = statisticsApi();
    renderAt("/statistik?jahr=2026");
    await screen.findByText("Höchster Monat");

    await user.selectOptions(screen.getByLabelText("Kategorie"), "11");
    await user.click(screen.getByRole("button", { name: "12 Monate" }));

    await waitFor(() =>
      expect(requestsTo(api, "GET", "/statistics/trend").map(query)).toContainEqual({
        kind: "expense",
        scope: "private",
        category: "11",
        range: "12m",
      }),
    );
    expect(screen.getByText("Dez 2025")).toBeInTheDocument(); // highest month
  });

  it("keeps kind and scope in the URL", async () => {
    const user = userEvent.setup();
    const api = statisticsApi();
    renderAt("/statistik?jahr=2026");
    await screen.findByRole("region", { name: "Kennzahlen" });

    await user.click(screen.getByRole("button", { name: "Einnahmen" }));
    await waitFor(() => expect(location()).toContain("art=einnahmen"));
    await user.click(screen.getByRole("button", { name: "Geschäftlich" }));
    await waitFor(() => expect(location()).toContain("bereich=geschaeftlich"));
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/statistics/year").map(query)).toContainEqual({
        kind: "income",
        scope: "business",
        year: "2026",
      }),
    );
    expect(await screen.findByRole("table", { name: "Ergebnisquote je Jahr" })).toBeInTheDocument();
  });

  it("shows the comparison as a folding list on the phone", async () => {
    const user = userEvent.setup();
    statisticsApi();
    renderAt("/statistik?jahr=2026");

    const list = await screen.findByRole("list", { name: "Ausgaben 2026 gegen 2025" });
    const freizeit = within(list).getByRole("button", { name: /Freizeit/ });
    expect(freizeit).toHaveAttribute("aria-expanded", "false");
    expect(within(list).queryByRole("button", { name: /Restaurants/ })).not.toBeInTheDocument();
    await user.click(freizeit);
    expect(within(list).getByRole("button", { name: /Restaurants/ })).toBeInTheDocument();
    expect(screen.queryByRole("table", { name: /nach Kategorie/ })).not.toBeInTheDocument();
  });

  it("says when there is no previous year", async () => {
    wide();
    statisticsApi({ "GET /statistics/year": () => Response.json(FIRST_YEAR_STATS) });
    renderAt("/statistik?jahr=2025");

    expect(await screen.findAllByText("kein Vorjahr")).not.toHaveLength(0);
    const table = screen.getByRole("table", { name: /2025 gegen 2024/ });
    const wohnen = within(table).getByRole("row", { name: /Wohnen/ });
    expect(within(wohnen).getAllByText("–")).toHaveLength(3);
  });

  it("says when the current year has no bookings yet", async () => {
    const current = new Date().getFullYear();
    const api = statisticsApi({ "GET /reports/years": () => Response.json([current - 1]) });
    renderAt(`/statistik?jahr=${current}`);
    expect(
      await screen.findByText(`Noch keine Einnahmen oder Ausgaben in ${current} (privat).`),
    ).toBeInTheDocument();
    expect(screen.getByLabelText("Jahr")).toHaveValue(String(current));
    expect(requestsTo(api, "GET", "/statistics/year")).toHaveLength(0);
  });

  it("points to capture and import without any bookings", async () => {
    const api = statisticsApi({ "GET /reports/years": () => Response.json([]) });
    renderAt("/statistik");

    expect(
      await screen.findByText("Noch keine Einnahmen oder Ausgaben (privat)."),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Zum Import" })).toHaveAttribute("href", "/import");
    expect(requestsTo(api, "GET", "/statistics/year")).toHaveLength(0);
  });

  it("is in the sidebar and on the more page", async () => {
    statisticsApi();
    renderAt("/mehr");
    expect(await screen.findAllByRole("link", { name: "Statistik" })).toHaveLength(2);
  });
});
