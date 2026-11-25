import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { Account } from "../../api/types";
import { ACCOUNTS, TREES, booking, fakeApi, requestsTo } from "../../test/fakeApi";
import { EXPENSES, INCOME, emptyReport, withPlanned } from "./fixtures";

/** Renders the current path and query, read back with `location()`. */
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

/** Desktop layout: every media query matches (jsdom's default in test-setup is the phone layout). */
function wide() {
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: true,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }));
}

const BUSINESS: Account = {
  id: 7,
  name: "Geschäftskonto",
  kind: "checking",
  scope: "business",
  balance: 90000,
};

/** Reports for 2026 private; every other year or scope answers the empty layout. */
function reportApi(extra: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json([...ACCOUNTS, BUSINESS]),
    "GET /categories": () => Response.json(TREES),
    "GET /reports/years": (_, url) =>
      Response.json(url.searchParams.get("scope") === "private" ? [2026, 2025] : [2025]),
    "GET /reports/expense/2026": (_, url) =>
      Response.json(
        url.searchParams.get("scope") === "private"
          ? EXPENSES
          : emptyReport("expense", 2026, "business"),
      ),
    "GET /reports/income/2026": (_, url) =>
      Response.json(
        url.searchParams.get("scope") === "private"
          ? INCOME
          : emptyReport("income", 2026, "business"),
      ),
    "GET /reports/expense/2025": (_, url) =>
      Response.json(emptyReport("expense", 2025, url.searchParams.get("scope") as "private")),
    "GET /reports/income/2025": (_, url) =>
      Response.json(emptyReport("income", 2025, url.searchParams.get("scope") as "private")),
    ...extra,
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("overview", () => {
  it("shows the year figures, the month table and the accounts of the scope", async () => {
    reportApi();
    renderAt("/?jahr=2026");

    expect(await screen.findByText("Einnahmen 2026")).toBeInTheDocument();
    const table = screen.getByRole("table", { name: /pro Monat 2026/ });
    const january = within(table).getByRole("row", { name: /Januar/ });
    expect(january).toHaveTextContent("+2.500,00 €");
    expect(january).toHaveTextContent("−1.120,00 €");
    expect(january).toHaveTextContent("+1.380,00 €");
    expect(within(table).getByRole("row", { name: /Dezember/ })).toHaveTextContent("–");
    expect(within(table).getByRole("row", { name: /Summe 2026/ })).toHaveTextContent("+7.550,00 €");

    const aside = screen.getByRole("complementary", { name: "Konten und Kostenarten" });
    expect(await within(aside).findByText("Vermögen privat")).toBeInTheDocument();
    expect(within(aside).getByText("Girokonto (Gruppe)")).toBeInTheDocument();
    expect(within(aside).queryByText("Geschäftskonto")).not.toBeInTheDocument();
    expect(within(aside).getByRole("link", { name: "Zur Ausgaben-Matrix" })).toHaveAttribute(
      "href",
      "/ausgaben?jahr=2026&bereich=privat",
    );
  });

  it("switches to the business view and keeps it apart", async () => {
    const user = userEvent.setup();
    const api = reportApi();
    renderAt("/");
    await screen.findByText("Einnahmen 2026");

    await user.click(screen.getByRole("button", { name: "Geschäftlich" }));

    // Business has data only in 2025, so that year is picked
    expect(await screen.findByText("Einnahmen 2025")).toBeInTheDocument();
    expect(location()).toBe("/?bereich=geschaeftlich");
    const aside = screen.getByRole("complementary", { name: "Konten und Kostenarten" });
    expect(await within(aside).findByText("Geschäftskonto")).toBeInTheDocument();
    await waitFor(() =>
      expect(
        requestsTo(api, "GET", "/reports/income/2025").map((request) =>
          new URL(request.url).searchParams.get("scope"),
        ),
      ).toContain("business"),
    );
    expect(window.localStorage.getItem("ff.reports.scope")).toBe("geschaeftlich");
  });

  it("says so when there is no data yet", async () => {
    reportApi({
      "GET /reports/years": () => Response.json([]),
      "GET /reports/expense/2026": () => Response.json(emptyReport("expense", 2026, "private")),
      "GET /reports/income/2026": () => Response.json(emptyReport("income", 2026, "private")),
    });
    vi.setSystemTime(new Date(2026, 10, 17));
    renderAt("/");
    expect(
      await screen.findByText("Noch keine Einnahmen oder Ausgaben (privat)."),
    ).toBeInTheDocument();
    vi.useRealTimers();
  });
});

describe("expenses matrix (desktop)", () => {
  it("shows groups, mains and rows and drills into a cell", async () => {
    wide();
    const user = userEvent.setup();
    const api = reportApi({
      "GET /reports/expense/2026/bookings": () =>
        Response.json([
          booking({ id: 1, date: "2026-02-03", amount: 15000, note: "Wocheneinkauf" }),
          booking({ id: 2, date: "2026-02-20", amount: 10000 }),
        ]),
    });
    renderAt("/ausgaben?jahr=2026&bereich=privat");

    const matrix = await screen.findByRole("table", { name: /Ausgaben 2026 nach Monat/ });
    expect(within(matrix).getByRole("row", { name: /Fixkosten/ })).toHaveTextContent("2.400,00");
    expect(within(matrix).getByRole("row", { name: /Bäckerei/ })).toHaveTextContent("archiviert");
    expect(within(matrix).getByRole("row", { name: /Summe Ausgaben/ })).toHaveTextContent(
      "2.995,00",
    );

    await user.click(
      within(matrix).getByRole("button", {
        name: "Lebensmittel › Supermarkt, Februar: −250,00\u00a0€",
      }),
    );

    const panel = await screen.findByRole("dialog", { name: "Lebensmittel › Supermarkt" });
    expect(
      within(panel).getByText("Februar 2026 · Privat · Variable Ausgaben"),
    ).toBeInTheDocument();
    expect(await within(panel).findByText("2 Buchungen")).toBeInTheDocument();
    expect(within(panel).getByText("Wocheneinkauf")).toBeInTheDocument();
    expect(within(panel).getAllByText("−250,00 €")).toHaveLength(2);
    const [request] = requestsTo(api, "GET", "/reports/expense/2026/bookings");
    expect(Object.fromEntries(new URL(request!.url).searchParams)).toEqual({
      scope: "private",
      month: "2",
      categoryId: "11",
    });

    // A booking opens for editing inside the panel
    await user.click(within(panel).getByRole("button", { name: /Wocheneinkauf/ }));
    expect(await within(panel).findByRole("button", { name: "Speichern" })).toBeInTheDocument();
    await user.click(within(panel).getByRole("button", { name: "‹ Zurück zur Zelle" }));
    expect(within(panel).getByText("2 Buchungen")).toBeInTheDocument();
  });

  it("drills into a cost-type subtotal and the year total", async () => {
    wide();
    const user = userEvent.setup();
    const api = reportApi({
      "GET /reports/expense/2026/bookings": () => Response.json([]),
    });
    renderAt("/ausgaben?jahr=2026");
    const matrix = await screen.findByRole("table", { name: /Ausgaben 2026 nach Monat/ });

    await user.click(
      within(matrix).getByRole("button", { name: "Fixkosten, ganzes Jahr: −2.400,00\u00a0€" }),
    );
    await screen.findByRole("dialog", { name: "Fixkosten" });
    await user.click(screen.getByRole("button", { name: "Schließen" }));
    await user.click(
      within(matrix).getByRole("button", { name: "Alle Ausgaben, ganzes Jahr: −2.995,00\u00a0€" }),
    );
    await screen.findByRole("dialog", { name: "Alle Ausgaben" });

    const queries = requestsTo(api, "GET", "/reports/expense/2026/bookings").map((request) =>
      Object.fromEntries(new URL(request.url).searchParams),
    );
    expect(queries).toEqual([{ scope: "private", costType: "fixed" }, { scope: "private" }]);
  });

  it("folds main categories", async () => {
    wide();
    const user = userEvent.setup();
    reportApi();
    renderAt("/ausgaben?jahr=2026");
    const matrix = await screen.findByRole("table", { name: /Ausgaben 2026 nach Monat/ });

    const toggle = within(matrix).getByRole("button", { name: "Lebensmittel" });
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    expect(within(matrix).queryByRole("row", { name: /Supermarkt/ })).not.toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Alle aufklappen" }));
    expect(within(matrix).getByRole("row", { name: /Supermarkt/ })).toBeInTheDocument();
  });

  it("changes the year via the select", async () => {
    wide();
    const user = userEvent.setup();
    reportApi();
    renderAt("/einnahmen?jahr=2026");
    await screen.findByRole("table", { name: /Einnahmen 2026 nach Monat/ });

    await user.selectOptions(screen.getByLabelText("Jahr"), "2025");
    expect(
      await screen.findByRole("heading", { level: 1, name: "Einnahmen 2025" }),
    ).toBeInTheDocument();
    expect(location()).toBe("/einnahmen?jahr=2025");
  });
});

describe("expenses on a phone", () => {
  it("shows one month, expands a main and drills into a row", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date(2026, 1, 10));
    const user = userEvent.setup();
    const api = reportApi({
      "GET /reports/expense/2026/bookings": () =>
        Response.json([booking({ id: 1, amount: 25000 })]),
    });
    renderAt("/ausgaben?jahr=2026");

    expect(await screen.findByRole("heading", { name: "Februar 2026" })).toBeInTheDocument();
    const list = screen.getByRole("list", { name: "Ausgaben Februar 2026 nach Kategorie" });
    expect(within(list).getByText("Fixkosten")).toBeInTheDocument();

    const groceries = within(list).getByRole("button", { name: /Lebensmittel/ });
    await user.click(groceries);
    expect(groceries).toHaveAttribute("aria-expanded", "true");
    // Bäckerei has nothing in February
    expect(within(list).queryByRole("button", { name: /Bäckerei/ })).not.toBeInTheDocument();
    await user.click(within(list).getByRole("button", { name: /Supermarkt/ }));

    await screen.findByRole("dialog", { name: "Lebensmittel › Supermarkt" });
    const [request] = requestsTo(api, "GET", "/reports/expense/2026/bookings");
    expect(Object.fromEntries(new URL(request!.url).searchParams)).toMatchObject({
      month: "2",
      categoryId: "11",
    });
    vi.useRealTimers();
  });

  it("steps through the months and switches to income", async () => {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date(2026, 1, 10));
    const user = userEvent.setup();
    reportApi();
    renderAt("/ausgaben?jahr=2026");

    await screen.findByRole("heading", { name: "Februar 2026" });
    await user.click(screen.getByRole("button", { name: "Vormonat" }));
    expect(screen.getByRole("heading", { name: "Januar 2026" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Vormonat" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Jahr" }));
    expect(
      screen.getByRole("list", { name: "Ausgaben Jahr 2026 nach Kategorie" }),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Einnahmen" }));
    expect(
      await screen.findByRole("heading", { level: 1, name: "Einnahmen 2026" }),
    ).toBeInTheDocument();
    expect(location()).toBe("/einnahmen?jahr=2026&bereich=privat");
    vi.useRealTimers();
  });
});

describe("planned wishlist line (WP-48)", () => {
  /** Expenses with the planned line in March 2026 unless the request turns it off. */
  function plannedApi(extra: Parameters<typeof fakeApi>[0] = {}) {
    return reportApi({
      "GET /reports/expense/2026": (_, url) =>
        Response.json(
          url.searchParams.get("includePlanned") === "false" ? EXPENSES : withPlanned(3),
        ),
      ...extra,
    });
  }

  function inMarch() {
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(new Date(2026, 2, 15));
  }

  afterEach(() => {
    vi.useRealTimers();
  });

  it("shows the marked row and totals in the matrix and switches them off", async () => {
    inMarch();
    wide();
    const user = userEvent.setup();
    const api = plannedApi();
    renderAt("/ausgaben?jahr=2026");

    const matrix = await screen.findByRole("table", { name: /Ausgaben 2026 nach Monat/ });
    const row = within(matrix).getByRole("row", { name: /Wunschliste \(geplant\)/ });
    const cell = within(row).getByRole("button", {
      name: "Wunschliste (geplant), März: −420,00\u00a0€, inkl. geplanter Wunschliste",
    });
    expect(cell).toHaveClass("app-planned");
    const total = within(matrix).getByRole("button", {
      name: /^Alle Ausgaben, März: −1\.235,00\u00a0€, inkl\. geplanter Wunschliste$/,
    });
    expect(total).toHaveClass("app-planned");
    // Other months and categories without the planned amount stay unmarked
    expect(
      within(matrix).getByRole("button", { name: "Alle Ausgaben, Februar: −1.060,00\u00a0€" }),
    ).not.toHaveClass("app-planned");
    expect(
      within(matrix).getByRole("button", { name: "Fixkosten, März: −800,00\u00a0€" }),
    ).not.toHaveClass("app-planned");
    expect(screen.getByText(/davon/)).toHaveTextContent("davon 420,00 € Wunschliste geplant");
    expect(screen.getByText(/kursiv und gestrichelt/)).toBeInTheDocument();

    await user.click(screen.getByRole("checkbox", { name: "Wunschliste einrechnen" }));
    await waitFor(() =>
      expect(within(matrix).queryByRole("row", { name: /Wunschliste/ })).not.toBeInTheDocument(),
    );
    expect(location()).toBe("/ausgaben?jahr=2026&wunschliste=aus");
    const last = requestsTo(api, "GET", "/reports/expense/2026").at(-1)!;
    expect(new URL(last.url).searchParams.get("includePlanned")).toBe("false");
    expect(screen.getByRole("checkbox", { name: "Wunschliste einrechnen" })).not.toBeChecked();
  });

  it("drills into the planned cell and a total that includes it", async () => {
    inMarch();
    wide();
    const user = userEvent.setup();
    plannedApi({
      "GET /reports/expense/2026/bookings": () =>
        Response.json([booking({ id: 1, date: "2026-03-02", amount: 1500 })]),
    });
    renderAt("/ausgaben?jahr=2026");
    const matrix = await screen.findByRole("table", { name: /Ausgaben 2026 nach Monat/ });

    await user.click(
      within(matrix).getByRole("button", { name: /^Wunschliste \(geplant\), März/ }),
    );
    const panel = await screen.findByRole("dialog", { name: "Wunschliste (geplant)" });
    expect(within(panel).getByText("2 offene Wünsche")).toBeInTheDocument();
    expect(within(panel).getByText("Fahrradhelm")).toBeInTheDocument();
    expect(within(panel).getByText("Kaffeemühle")).toBeInTheDocument();
    expect(within(panel).getByRole("link", { name: "Zur Wunschliste" })).toHaveAttribute(
      "href",
      "/wunschliste",
    );

    await user.click(within(panel).getByRole("button", { name: "Schließen" }));
    await user.click(within(matrix).getByRole("button", { name: /^Lebensmittel, März/ }));
    const main = await screen.findByRole("dialog", { name: "Lebensmittel" });
    expect(await within(main).findByText("1 Buchung + Wunschliste (geplant)")).toBeInTheDocument();
    expect(within(main).getByRole("link", { name: /Wunschliste \(geplant\)/ })).toBeInTheDocument();
    // 15,00 € booked + 420,00 € planned
    expect(within(main).getAllByText("−435,00 €").length).toBeGreaterThan(0);
  });

  it("hatches the planned part of the month bar on the overview", async () => {
    inMarch();
    plannedApi();
    renderAt("/?jahr=2026");

    await screen.findByText("Einnahmen 2026");
    expect(screen.getByTestId("planned-bar-3")).toBeInTheDocument();
    expect(screen.queryByTestId("planned-bar-2")).not.toBeInTheDocument();
    expect(screen.getByText("Wunschliste geplant")).toBeInTheDocument();
    expect(screen.getByText(/davon/, { selector: ".app-planned-share" })).toHaveTextContent(
      "davon 420,00 € Wunschliste geplant",
    );
    const table = screen.getByRole("table", { name: /pro Monat 2026/ });
    const march = within(table).getByRole("row", { name: /März/ });
    expect(within(march).getByText("−1.235,00 €")).toHaveClass("app-planned");
    expect(screen.getByRole("checkbox", { name: "Wunschliste einrechnen" })).toBeChecked();
  });

  it("has no toggle for other years or the business scope", async () => {
    inMarch();
    wide();
    plannedApi();
    renderAt("/ausgaben?jahr=2026&bereich=geschaeftlich");
    await screen.findByRole("heading", { level: 1, name: /Ausgaben/ });
    expect(screen.queryByRole("checkbox", { name: "Wunschliste einrechnen" })).toBeNull();
  });

  it("marks the row in the phone month view", async () => {
    inMarch();
    const user = userEvent.setup();
    plannedApi();
    renderAt("/ausgaben?jahr=2026");

    expect(await screen.findByRole("heading", { name: "März 2026" })).toBeInTheDocument();
    const list = screen.getByRole("list", { name: "Ausgaben März 2026 nach Kategorie" });
    expect(screen.getByRole("checkbox", { name: "Wunschliste einrechnen" })).toBeChecked();
    await user.click(within(list).getByRole("button", { name: /Lebensmittel/ }));
    const planned = within(list).getByRole("button", { name: /Wunschliste \(geplant\)/ });
    expect(within(planned).getByText("420,00 €")).toHaveClass("app-planned");
    await user.click(planned);
    expect(
      await screen.findByRole("dialog", { name: "Wunschliste (geplant)" }),
    ).toBeInTheDocument();
  });
});
