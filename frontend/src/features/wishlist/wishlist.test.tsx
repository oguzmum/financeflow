import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { ACCOUNTS, TREES, fakeApi, problem, requestsTo } from "../../test/fakeApi";
import { summary, wish } from "./fixtures";
import type { WishItem, WishStatus } from "./model";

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

const OPEN: WishItem[] = [
  wish({
    id: 1,
    name: "Fahrradhelm",
    price: 12000,
    priority: "high",
    addedOn: "2026-09-01",
    ageDays: 85,
    ageText: "2 Monate",
    reason: "Der alte ist kaputt",
    url: "https://example.org/helm",
  }),
  wish({
    id: 2,
    name: "Kaffeemühle",
    price: 40000,
    expectedPrice: 30000,
    addedOn: "2025-10-01",
    ageDays: 420,
    ageText: "1 Jahr 1 Monat",
    highlight: "long",
  }),
  wish({
    id: 3,
    name: "Zimmerpflanze",
    price: 3000,
    priority: "low",
    addedOn: "2026-08-01",
    ageDays: 116,
    ageText: "3 Monate",
    highlight: "notice",
    excludeFromExpenses: true,
  }),
];

const BOUGHT: WishItem[] = [
  wish({
    id: 4,
    name: "Rucksack",
    price: 9000,
    status: "bought",
    paidPrice: 7500,
    closedOn: "2026-05-10",
    addedOn: "2026-03-01",
    ageDays: 70,
    ageText: "10 Wochen",
  }),
];

const DROPPED: WishItem[] = [
  wish({
    id: 5,
    name: "Smartwatch",
    price: 25000,
    status: "dropped",
    closedOn: "2026-07-01",
    dropReason: "Brauche ich nicht",
    ageText: "4 Monate",
  }),
];

const SUMMARY = summary({
  openCount: 3,
  boughtCount: 1,
  droppedCount: 1,
  openListTotal: 55000,
  openCountedTotal: 45000,
  plannedExpense: 42000,
  plannedCategoryId: 11,
  perPriority: { high: 12000, medium: 40000, low: 3000 },
  boughtYears: [{ year: 2026, count: 1, paidTotal: 7500, averageDays: 70 }],
  droppedListTotal: 25000,
});

const LISTS: Record<WishStatus, WishItem[]> = { open: OPEN, bought: BOUGHT, dropped: DROPPED };

function wishApi(extra: Parameters<typeof fakeApi>[0] = {}, overview = SUMMARY) {
  return fakeApi({
    "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
    "GET /accounts": () => Response.json(ACCOUNTS),
    "GET /categories": () => Response.json(TREES),
    "GET /wishlist/items": (_, url) =>
      Response.json({
        items: LISTS[(url.searchParams.get("status") ?? "open") as WishStatus],
        summary: overview,
      }),
    "GET /wishlist/settings": () =>
      Response.json({ noticeDays: 90, longDays: 365, plannedCategoryId: 11 }),
    ...extra,
  });
}

const created = (body: unknown) =>
  Response.json({ ...OPEN[0], ...(body as object), id: 9 }, { status: 201 });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 25));
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("wishlist page (desktop)", () => {
  it("shows the summary, tabs with counts and the open table with tags", async () => {
    wide();
    wishApi();
    renderAt("/wunschliste");

    const table = await screen.findByRole("table", { name: "Wünsche: Offen" });
    const summaryCard = screen.getByRole("region", { name: "Zusammenfassung" });
    expect(summaryCard).toHaveTextContent("Offen: 3 Wünsche · 550,00 €");
    expect(summaryCard).toHaveTextContent(
      "davon in Ausgaben eingerechnet: 420,00 € unter Lebensmittel › Supermarkt, November",
    );
    expect(within(summaryCard).getByText("Hoch")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Offen (3)" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(screen.getByRole("button", { name: "Gekauft (1)" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Verworfen (1)" })).toBeInTheDocument();

    const rows = within(table).getAllByRole("row").slice(1);
    // Priority first, then the oldest
    expect(rows.map((row) => within(row).getAllByRole("rowheader")[0]!.textContent)).toEqual([
      expect.stringContaining("Fahrradhelm"),
      expect.stringContaining("Kaffeemühle"),
      expect.stringContaining("Zimmerpflanze"),
    ]);
    expect(within(rows[0]!).getByRole("link", { name: "Link zu Fahrradhelm" })).toHaveAttribute(
      "href",
      "https://example.org/helm",
    );
    expect(within(rows[0]!).getByText("Der alte ist kaputt")).toBeInTheDocument();
    expect(within(rows[1]!).getByText("sehr lange")).toHaveClass("app-tag--warn");
    expect(within(rows[1]!).getByText("300,00 €")).toBeInTheDocument();
    expect(within(rows[2]!).getByText("lange")).toBeInTheDocument();
    expect(within(rows[2]!).getByText("nicht in Ausgaben")).toBeInTheDocument();
    expect(within(rows[0]!).getByText("—")).toBeInTheDocument();
  });

  it("sorts, filters and searches with the state in the URL, and resets", async () => {
    wide();
    const user = userEvent.setup();
    wishApi();
    renderAt("/wunschliste?sort=preis");

    const table = await screen.findByRole("table", { name: "Wünsche: Offen" });
    expect(within(table).getAllByRole("row")[1]).toHaveTextContent("Kaffeemühle");

    await user.selectOptions(screen.getByRole("combobox", { name: "Priorität filtern" }), "low");
    expect(location()).toBe("/wunschliste?sort=preis&prio=niedrig");
    expect(within(table).getAllByRole("row")).toHaveLength(2);

    await user.type(screen.getByRole("searchbox", { name: /Suche/ }), "xyz");
    expect(await screen.findByText("Kein Wunsch passt")).toBeInTheDocument();
    expect(location()).toContain("q=xyz");
    await user.click(screen.getAllByRole("button", { name: "Filter zurücksetzen" }).at(-1)!);
    expect(location()).toBe("/wunschliste?sort=preis");
    expect(await screen.findByRole("table", { name: "Wünsche: Offen" })).toBeInTheDocument();
  });

  it("marks a wish as bought with the counted price and today", async () => {
    wide();
    const user = userEvent.setup();
    const api = wishApi({
      "POST /wishlist/items/2/buy": () => Response.json({ ...OPEN[1], status: "bought" }),
    });
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });

    await user.click(screen.getByRole("button", { name: "Kaffeemühle: gekauft" }));
    const dialog = await screen.findByRole("dialog", { name: "„Kaffeemühle“ gekauft" });
    expect(within(dialog).getByRole("textbox", { name: "Bezahlt" })).toHaveValue("300,00");
    expect(within(dialog).getByLabelText("Gekauft am")).toHaveValue("2026-11-25");
    await user.clear(within(dialog).getByRole("textbox", { name: "Bezahlt" }));
    await user.type(within(dialog).getByRole("textbox", { name: "Bezahlt" }), "289");
    await user.click(within(dialog).getByRole("button", { name: "Als gekauft markieren" }));

    expect(
      await screen.findByText("„Kaffeemühle“ als gekauft markiert.", { selector: ".app-status" }),
    ).toBeInTheDocument();
    const [request] = requestsTo(api, "POST", "/wishlist/items/2/buy");
    expect(await request!.json()).toEqual({ paidPrice: 28900, closedOn: "2026-11-25" });
  });

  it("drops a wish with a reason and shows a server error", async () => {
    wide();
    const user = userEvent.setup();
    let calls = 0;
    const api = wishApi({
      "POST /wishlist/items/3/drop": () =>
        ++calls === 1
          ? problem(422, "WISH_STATUS", "Der Wunsch ist nicht mehr offen.")
          : Response.json({ ...OPEN[2], status: "dropped" }),
    });
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });

    await user.click(screen.getByRole("button", { name: "Zimmerpflanze verwerfen" }));
    const dialog = await screen.findByRole("dialog", { name: "„Zimmerpflanze“ verwerfen" });
    await user.type(
      within(dialog).getByRole("textbox", { name: "Grund (optional)" }),
      "Kein Platz",
    );
    await user.click(within(dialog).getByRole("button", { name: "Verwerfen" }));
    expect(await within(dialog).findByRole("alert")).toHaveTextContent("nicht mehr offen");

    await user.click(within(dialog).getByRole("button", { name: "Verwerfen" }));
    expect(
      await screen.findByText("„Zimmerpflanze“ verworfen.", { selector: ".app-status" }),
    ).toBeInTheDocument();
    const requests = requestsTo(api, "POST", "/wishlist/items/3/drop");
    expect(await requests[1]!.json()).toEqual({ closedOn: "2026-11-25", dropReason: "Kein Platz" });
  });

  it("shows the bought history with the year summary and reopens a wish", async () => {
    wide();
    const user = userEvent.setup();
    const api = wishApi({
      "POST /wishlist/items/4/reopen": () => Response.json({ ...BOUGHT[0], status: "open" }),
    });
    renderAt("/wunschliste?status=gekauft");

    const table = await screen.findByRole("table", { name: "Wünsche: Gekauft" });
    expect(
      screen.getByText("2026: 1 Kauf · 75,00 € · Ø 70 Tage auf der Liste"),
    ).toBeInTheDocument();
    const row = within(table).getAllByRole("row")[1]!;
    expect(row).toHaveTextContent("90,00 € →");
    expect(within(row).getByText("−15,00 €")).toHaveClass("app-diff--less");
    expect(row).toHaveTextContent("10.05.2026");

    await user.click(within(row).getByRole("button", { name: "Rucksack wieder öffnen" }));
    expect(
      await screen.findByText("„Rucksack“ ist wieder offen.", { selector: ".app-status" }),
    ).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/wishlist/items/4/reopen")).toHaveLength(1);
  });

  it("shows the dropped history and deletes after a confirm", async () => {
    wide();
    const user = userEvent.setup();
    const confirm = vi
      .spyOn(window, "confirm")
      .mockReturnValueOnce(false)
      .mockReturnValueOnce(true);
    const api = wishApi({ "DELETE /wishlist/items/5": () => new Response(null, { status: 204 }) });
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });

    await user.click(screen.getByRole("button", { name: "Verworfen (1)" }));
    expect(location()).toBe("/wunschliste?status=verworfen");
    const table = await screen.findByRole("table", { name: "Wünsche: Verworfen" });
    expect(screen.getByText("1 Wunsch verworfen · 250,00 € nicht ausgegeben")).toBeInTheDocument();
    expect(table).toHaveTextContent("Brauche ich nicht");

    await user.click(within(table).getByRole("button", { name: "Smartwatch löschen" }));
    expect(requestsTo(api, "DELETE", "/wishlist/items/5")).toHaveLength(0);
    await user.click(within(table).getByRole("button", { name: "Smartwatch löschen" }));
    expect(
      await screen.findByText("„Smartwatch“ gelöscht.", { selector: ".app-status" }),
    ).toBeInTheDocument();
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(requestsTo(api, "DELETE", "/wishlist/items/5")).toHaveLength(1);
  });

  it("adds wishes with 'Speichern & nächstes' and validates", async () => {
    wide();
    const user = userEvent.setup();
    const api = wishApi({
      "POST /wishlist/items": async (request) => created(await request.clone().json()),
    });
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });

    await user.click(screen.getByRole("button", { name: "Wunsch hinzufügen" }));
    const panel = screen.getByRole("complementary", { name: "Wunsch hinzufügen" });
    await user.click(within(panel).getByRole("button", { name: "Speichern" }));
    expect(within(panel).getByText("Name fehlt.")).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/wishlist/items")).toHaveLength(0);

    await user.type(within(panel).getByRole("textbox", { name: "Name" }), "Wanderschuhe");
    await user.type(within(panel).getByRole("textbox", { name: "Preis" }), "159,90");
    await user.type(
      within(panel).getByRole("textbox", { name: "Erwarteter Preis (optional)" }),
      "120",
    );
    await user.click(within(panel).getByRole("button", { name: "Hoch" }));
    await user.clear(within(panel).getByLabelText("Seit"));
    await user.type(within(panel).getByLabelText("Seit"), "2025-03-01");
    await user.click(
      within(panel).getByRole("checkbox", { name: "Nicht in Ausgaben einbeziehen" }),
    );
    await user.click(within(panel).getByRole("button", { name: "Speichern & nächstes" }));

    expect(await within(panel).findByRole("status")).toHaveTextContent(
      "„Wanderschuhe“ gespeichert. Nächster Wunsch:",
    );
    expect(within(panel).getByRole("textbox", { name: "Name" })).toHaveValue("");
    expect(within(panel).getByRole("textbox", { name: "Name" })).toHaveFocus();
    // Date and priority stay for the next entry
    expect(within(panel).getByLabelText("Seit")).toHaveValue("2025-03-01");
    expect(within(panel).getByRole("button", { name: "Hoch" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    const [request] = requestsTo(api, "POST", "/wishlist/items");
    expect(await request!.json()).toEqual({
      name: "Wanderschuhe",
      price: 15990,
      expectedPrice: 12000,
      addedOn: "2025-03-01",
      priority: "high",
      excludeFromExpenses: true,
    });

    await user.type(within(panel).getByRole("textbox", { name: "Name" }), "Stirnlampe");
    await user.type(within(panel).getByRole("textbox", { name: "Preis" }), "35");
    await user.click(within(panel).getByRole("button", { name: "Speichern" }));
    expect(await screen.findByText("„Stirnlampe“ hinzugefügt.")).toBeInTheDocument();
    expect(screen.queryByRole("complementary", { name: "Wunsch hinzufügen" })).toBeNull();
  });

  it("shows field errors from the server", async () => {
    wide();
    const user = userEvent.setup();
    wishApi({
      "POST /wishlist/items": () =>
        Response.json(
          {
            type: "/problems/validation",
            title: "Ungültig",
            status: 400,
            code: "VALIDATION",
            detail: "Eingaben prüfen.",
            errors: [{ field: "url", message: "Kein gültiger Link." }],
          },
          { status: 400, headers: { "Content-Type": "application/problem+json" } },
        ),
    });
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });
    await user.click(screen.getByRole("button", { name: "Wunsch hinzufügen" }));
    const panel = screen.getByRole("complementary", { name: "Wunsch hinzufügen" });
    await user.type(within(panel).getByRole("textbox", { name: "Name" }), "Lampe");
    await user.type(within(panel).getByRole("textbox", { name: "Preis" }), "20");
    await user.click(within(panel).getByRole("button", { name: "Speichern" }));
    expect(await within(panel).findByText("Kein gültiger Link.")).toBeInTheDocument();
  });

  it("edits the settings and hints at a missing category", async () => {
    wide();
    const user = userEvent.setup();
    const api = wishApi(
      {
        "GET /wishlist/settings": () => Response.json({ noticeDays: 90, longDays: 365 }),
        "PUT /wishlist/settings": async (request) => Response.json(await request.clone().json()),
      },
      { ...SUMMARY, plannedCategoryId: undefined },
    );
    renderAt("/wunschliste");
    await screen.findByRole("table", { name: "Wünsche: Offen" });
    expect(screen.getByText(/Kategorie für geplante Ausgaben fehlt/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Einstellungen öffnen" }));
    const dialog = await screen.findByRole("dialog", { name: "Einstellungen der Wunschliste" });
    const longDays = await within(dialog).findByRole("textbox", { name: "„sehr lange“ ab Tagen" });
    await user.clear(longDays);
    await user.type(longDays, "60");
    await user.click(within(dialog).getByRole("button", { name: "Speichern" }));
    expect(within(dialog).getByText("Muss größer sein als „lange“.")).toBeInTheDocument();

    await user.clear(longDays);
    await user.type(longDays, "400");
    await user.selectOptions(
      within(dialog).getByRole("combobox", { name: "Kategorie für geplante Ausgaben" }),
      "Wohnen",
    );
    await user.click(within(dialog).getByRole("button", { name: "Speichern" }));
    expect(
      await screen.findByText("Einstellungen gespeichert.", { selector: ".app-status" }),
    ).toBeInTheDocument();
    const [request] = requestsTo(api, "PUT", "/wishlist/settings");
    expect(await request!.json()).toEqual({ noticeDays: 90, longDays: 400, plannedCategoryId: 20 });
  });

  it("shows the empty state", async () => {
    wide();
    const user = userEvent.setup();
    fakeApi({
      "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
      "GET /accounts": () => Response.json(ACCOUNTS),
      "GET /categories": () => Response.json(TREES),
      "GET /wishlist/items": () => Response.json({ items: [], summary: summary() }),
    });
    renderAt("/wunschliste");
    expect(await screen.findByText("Keine Wünsche")).toBeInTheDocument();
    const buttons = screen.getAllByRole("button", { name: "Wunsch hinzufügen" });
    expect(buttons).toHaveLength(2);
    await user.click(buttons[1]!);
    expect(screen.getByRole("complementary", { name: "Wunsch hinzufügen" })).toBeInTheDocument();
  });
});

describe("wishlist on a phone", () => {
  it("shows one card per wish with 'Gekauft' and the rest in a menu", async () => {
    const user = userEvent.setup();
    wishApi({
      "PUT /wishlist/items/1": async (request) => Response.json(await request.clone().json()),
    });
    renderAt("/wunschliste");

    const cards = await screen.findByRole("list", { name: "Wünsche" });
    expect(screen.queryByRole("table")).toBeNull();
    const items = within(cards).getAllByRole("listitem");
    expect(items).toHaveLength(3);
    expect(items[1]).toHaveTextContent("Kaffeemühle");
    expect(items[1]).toHaveTextContent("300,00 €");
    expect(within(items[1]!).getByText("sehr lange")).toBeInTheDocument();
    expect(within(items[0]!).getByRole("button", { name: "Fahrradhelm: gekauft" })).toHaveClass(
      "ff-btn--primary",
    );

    await user.click(
      within(items[0]!).getByRole("button", { name: "Weitere Aktionen für Fahrradhelm" }),
    );
    await user.click(within(items[0]!).getByRole("button", { name: "Bearbeiten" }));
    const sheet = await screen.findByRole("dialog", { name: "Fahrradhelm" });
    expect(within(sheet).getByRole("textbox", { name: "Preis" })).toHaveValue("120,00");
    await user.click(within(sheet).getByRole("button", { name: "Speichern" }));
    expect(
      await screen.findByText("„Fahrradhelm“ gespeichert.", { selector: ".app-status" }),
    ).toBeInTheDocument();
  });

  it("is reachable from the more page", async () => {
    wishApi();
    renderAt("/mehr");
    const links = await screen.findAllByRole("link", { name: /Wunschliste/ });
    expect(links.length).toBeGreaterThan(0);
    for (const link of links) expect(link).toHaveAttribute("href", "/wunschliste");
    expect(screen.getByRole("heading", { name: "Planung" })).toBeInTheDocument();
  });
});
