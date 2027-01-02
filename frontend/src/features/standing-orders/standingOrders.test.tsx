import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type {
  OverviewItem,
  StandingOrder,
  StandingOrderOverview,
  StandingOrderSummary,
} from "../../api/types";
import {
  ACCOUNTS,
  TREES,
  booking,
  fakeApi,
  problem,
  requestsTo,
  systemInfo,
} from "../../test/fakeApi";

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

const item = (partial: Partial<OverviewItem> & Pick<OverviewItem, "standingOrderId" | "name">) =>
  ({
    kind: "expense",
    interval: "monthly",
    dueDate: "2026-11-01",
    amount: 1000,
    status: "booked",
    ...partial,
  }) as OverviewItem;

/** Fictional November 2026 of "Girokonto" (id 1). */
const OVERVIEW: StandingOrderOverview = {
  accountId: 1,
  year: 2026,
  month: 11,
  income: {
    items: [
      item({
        standingOrderId: 10,
        name: "Gehalt",
        kind: "income",
        dueDate: "2026-11-27",
        amount: 285000,
        status: "planned",
        category: { id: 40, main: "Gehalt" },
      }),
    ],
    total: 285000,
  },
  costs: {
    items: [
      item({
        standingOrderId: 11,
        name: "Miete",
        amount: 82000,
        bookingId: 501,
        category: { id: 20, main: "Wohnen" },
        nextAmountChange: { validFrom: "2027-01-01", amount: 86000 },
      }),
      item({
        standingOrderId: 12,
        name: "Fitnessstudio",
        amount: 2990,
        status: "skipped",
        category: { id: 11, main: "Lebensmittel", subcategory: "Supermarkt" },
      }),
    ],
    // The skipped one doesn't count
    total: 82000,
  },
  transfers: {
    items: [
      item({
        standingOrderId: 13,
        name: "Jahreskosten",
        kind: "transfer",
        amount: 9500,
        toAccount: { id: 2, name: "Tagesgeld" },
        recommendedAmount: 8919,
      }),
      item({
        standingOrderId: 14,
        name: "Spaßgeld",
        kind: "transfer",
        amount: 15000,
        status: "planned",
        toAccount: { id: 3, name: "Bargeld" },
        bookingError: "Das Zielkonto „Bargeld“ ist geschlossen.",
      }),
    ],
    total: 24500,
  },
  left: 178500,
  recommendations: [
    {
      account: { id: 2, name: "Tagesgeld" },
      recommendedMonthly: 8919,
      actualMonthly: 9500,
      yearlyTotal: 107022,
      paidFrom: [
        {
          standingOrderId: 20,
          name: "Autoclub",
          account: { id: 2, name: "Tagesgeld" },
          interval: "yearly",
          amount: 5400,
          yearlyAmount: 5400,
          nextDueDate: "2027-01-10",
        },
        {
          standingOrderId: 21,
          name: "Rundfunk",
          account: { id: 1, name: "Girokonto" },
          interval: "quarterly",
          amount: 5508,
          yearlyAmount: 22032,
        },
      ],
    },
  ],
  plannedChanges: [
    {
      standingOrderId: 11,
      name: "Miete",
      validFrom: "2027-01-01",
      amount: 86000,
      previousAmount: 82000,
    },
  ],
  errors: [
    { standingOrderId: 14, name: "Spaßgeld", message: "Das Zielkonto „Bargeld“ ist geschlossen." },
  ],
};

const summaryOf = (
  partial: Partial<StandingOrderSummary> & Pick<StandingOrderSummary, "id" | "name">,
): StandingOrderSummary => ({
  kind: "expense",
  account: { id: 1, name: "Girokonto" },
  interval: "monthly",
  anchorDate: "2026-01-01",
  ended: false,
  currentAmount: 1000,
  ...partial,
});

const ORDERS: StandingOrderSummary[] = [
  summaryOf({ id: 10, name: "Gehalt", kind: "income", currentAmount: 285000 }),
  summaryOf({ id: 11, name: "Miete", currentAmount: 82000 }),
  summaryOf({
    id: 14,
    name: "Spaßgeld",
    kind: "transfer",
    toAccount: { id: 3, name: "Bargeld" },
    bookingError: "Das Zielkonto „Bargeld“ ist geschlossen.",
  }),
  summaryOf({
    id: 15,
    name: "Altvertrag",
    anchorDate: "2023-02-01",
    endDate: "2025-12-31",
    ended: true,
    currentAmount: 2490,
  }),
];

const ORDER: StandingOrder = {
  id: 11,
  name: "Miete",
  kind: "expense",
  account: { id: 1, name: "Girokonto" },
  category: { id: 20, main: "Wohnen" },
  interval: "monthly",
  anchorDate: "2026-01-01",
  bookFrom: "2026-01-01",
  note: "Wohnung",
  ended: false,
  currentAmount: 82000,
  amounts: [
    { validFrom: "2026-01-01", amount: 82000 },
    { validFrom: "2027-01-01", amount: 86000 },
  ],
  upcoming: [
    { dueDate: "2026-12-01", amount: 82000, status: "planned" },
    { dueDate: "2027-01-01", amount: 86000, status: "planned" },
    { dueDate: "2027-02-01", amount: 86000, status: "planned" },
  ],
  recent: [
    { dueDate: "2026-11-01", amount: 82000, status: "booked", bookingId: 501 },
    { dueDate: "2026-10-01", amount: 82000, status: "skipped" },
  ],
};

const base = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
  "GET /standing-orders": () => Response.json(ORDERS),
  "GET /standing-orders/overview": () => Response.json(OVERVIEW),
  "GET /standing-orders/11": () => Response.json(ORDER),
  "GET /financings": () => Response.json([]),
  "GET /repayment-plans": () => Response.json([]),
  "GET /repayment-plan": () => Response.json({}),
  "GET /repayment-settings": () => Response.json({ suggestion: {} }),
};

const region = (name: string) => screen.getByRole("region", { name });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 25, 12));
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("monthly overview", () => {
  it("lists a financing payment under Kosten with tag, link and the financing's skip endpoint", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "GET /standing-orders/overview": () =>
        Response.json({
          ...OVERVIEW,
          costs: {
            items: [
              ...OVERVIEW.costs.items,
              {
                financingId: 5,
                paymentKind: "installment",
                balloon: false,
                name: "Auto",
                kind: "expense",
                interval: "monthly",
                dueDate: "2026-11-15",
                amount: 25000,
                status: "booked",
                bookingId: 800,
                category: { id: 20, main: "Wohnen" },
              },
            ],
            total: 107000,
          },
        }),
      "PUT /financings/5/payments/2026-11-15/installment/skip": () =>
        Response.json({
          dueDate: "2026-11-15",
          kind: "installment",
          payment: 25000,
          interest: 0,
          principal: 25000,
          remaining: 0,
          status: "skipped",
          assumed: false,
          last: false,
          balloon: false,
        }),
    });
    renderAt("/dauerauftraege?ansicht=monat");
    const costs = await screen.findByRole("region", { name: "Kosten" });
    const row = within(within(costs).getByRole("table"))
      .getByRole("link", { name: "Auto" })
      .closest("tr")!;
    expect(within(row).getByRole("link", { name: "Auto" })).toHaveAttribute(
      "href",
      "/finanzierungen/5",
    );
    expect(within(row).getByText("Finanzierung")).toBeInTheDocument();

    await user.click(within(row).getByRole("button", { name: "Auto, 15.11.2026 aussetzen" }));
    await user.click(
      within(row).getByRole("button", {
        name: "Auto, 15.11.2026: aussetzen, die Buchung wird gelöscht",
      }),
    );
    expect(await screen.findByText("Auto, 15.11.2026: ausgesetzt.")).toBeInTheDocument();
    expect(
      requestsTo(api, "PUT", "/financings/5/payments/2026-11-15/installment/skip"),
    ).toHaveLength(1);
  });

  it("shows the server's sums, struck-through skipped items and no sum for recommendations", async () => {
    const api = fakeApi(base);
    renderAt("/dauerauftraege?ansicht=monat");

    const summary = await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(within(summary).getByText(/^\+2\.850,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/^−820,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/^−245,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/^1\.785,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/Kosten 28,8/)).toBeInTheDocument();

    const url = new URL(requestsTo(api, "GET", "/standing-orders/overview")[0]!.url);
    expect(url.searchParams.get("accountId")).toBe("1");
    expect(url.searchParams.get("year")).toBe("2026");
    expect(url.searchParams.get("month")).toBe("11");

    const costs = within(region("Kosten")).getByRole("table");
    const fitness = within(costs).getByRole("link", { name: "Fitnessstudio" }).closest("tr")!;
    expect(within(fitness).getByText("Ausgesetzt")).toBeInTheDocument();
    expect(within(fitness).getByText(/^−29,90/)).toHaveClass("app-so-struck");
    expect(within(costs).getByText(/ab 01\.01\.2027: 860,00/)).toBeInTheDocument();

    // Recommendation: a dashed tag on the transfer, and the side card; the section total stays 245,00
    const transfers = region("Überträge");
    const row = within(within(transfers).getByRole("table"))
      .getByRole("link", { name: "Jahreskosten" })
      .closest("tr")!;
    expect(within(row).getByText("Empfehlung").closest(".app-so-reco")).toHaveTextContent(/89,19/);
    expect(within(transfers).getAllByText(/^−245,00/)[0]).toBeInTheDocument();
    const card = screen.getByRole("heading", { name: "Tagesgeld" }).closest("article")!;
    expect(within(card).getByText("Übertrag pro Monat")).toBeInTheDocument();
    expect(within(card).getByText("Jan · Autoclub")).toBeInTheDocument();
    // debited from another account than the overview's: named (WP-55); from the overview's own account: not
    expect(within(card).getByText("· von Tagesgeld")).toBeInTheDocument();
    expect(within(card).queryByText("· von Girokonto")).not.toBeInTheDocument();
    expect(within(card).getByText(/4 × 55,08/)).toBeInTheDocument();
    expect(within(card).getByText(/^1\.070,22/)).toBeInTheDocument();

    // Booking error: banner with link, and a tag on the row
    expect(screen.getByRole("alert")).toHaveTextContent("1 Dauerauftrag konnte nicht buchen");
    expect(
      within(screen.getByRole("alert")).getByRole("link", { name: "Spaßgeld" }),
    ).toHaveAttribute("href", "/dauerauftraege/14");
    const spass = within(within(transfers).getByRole("table"))
      .getByRole("link", { name: "Spaßgeld" })
      .closest("tr")!;
    expect(within(spass).getByText("Fehler")).toBeInTheDocument();

    expect(screen.getByText(/ab 01\.01\.2027, bisher 820,00/)).toBeInTheDocument();
  });

  it("steps to the next month", async () => {
    const user = userEvent.setup();
    const api = fakeApi(base);
    renderAt("/dauerauftraege?ansicht=monat");
    await screen.findByRole("region", { name: "Zusammenfassung" });
    await user.click(screen.getByRole("button", { name: "Nächster Monat" }));
    expect(screen.getByText("Dezember 2026")).toBeInTheDocument();
    await waitFor(() => {
      const url = new URL(requestsTo(api, "GET", "/standing-orders/overview").at(-1)!.url);
      expect(url.searchParams.get("month")).toBe("12");
    });
  });

  it("skips a booked occurrence only after a second click, and undoes a skip", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PUT /standing-orders/11/occurrences/2026-11-01/skip": () =>
        Response.json({ dueDate: "2026-11-01", amount: 82000, status: "skipped" }),
      "DELETE /standing-orders/12/occurrences/2026-11-01/skip": () =>
        Response.json({ dueDate: "2026-11-01", amount: 2990, status: "booked", bookingId: 9 }),
    });
    renderAt("/dauerauftraege?ansicht=monat");
    await screen.findByRole("region", { name: "Zusammenfassung" });
    const overviewCalls = requestsTo(api, "GET", "/standing-orders/overview").length;

    await user.click(screen.getByRole("button", { name: "Miete, 01.11.2026 aussetzen" }));
    expect(requestsTo(api, "PUT", "/standing-orders/11/occurrences/2026-11-01/skip")).toHaveLength(
      0,
    );
    await user.click(
      screen.getByRole("button", {
        name: "Miete, 01.11.2026: aussetzen, die Buchung wird gelöscht",
      }),
    );
    expect(await screen.findByText("Miete, 01.11.2026: ausgesetzt.")).toBeInTheDocument();
    expect(requestsTo(api, "PUT", "/standing-orders/11/occurrences/2026-11-01/skip")).toHaveLength(
      1,
    );
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/standing-orders/overview").length).toBeGreaterThan(
        overviewCalls,
      ),
    );
    // Balances are refetched too (the booking is gone)
    expect(requestsTo(api, "GET", "/accounts").length).toBeGreaterThan(1);

    await user.click(
      screen.getByRole("button", {
        name: "Fitnessstudio, 01.11.2026: Aussetzen rückgängig machen",
      }),
    );
    expect(
      await screen.findByText("Fitnessstudio, 01.11.2026: wieder aktiv und gebucht."),
    ).toBeInTheDocument();
  });

  it("opens the actions of a row in a sheet on the phone", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/dauerauftraege?ansicht=monat");
    const income = await screen.findByRole("region", { name: "Einnahmen" });
    await user.click(
      within(within(income).getByRole("list")).getByRole("button", { name: /Gehalt/ }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Ausführung Gehalt, 27.11." });
    expect(
      within(sheet).getByRole("button", { name: "Diesen Monat aussetzen" }),
    ).toBeInTheDocument();
    expect(within(sheet).getByRole("link", { name: "Dauerauftrag öffnen" })).toHaveAttribute(
      "href",
      "/dauerauftraege/10",
    );
  });

  it("offers to create the first order when the account has none", async () => {
    fakeApi({ ...base, "GET /standing-orders": () => Response.json([]) });
    renderAt("/dauerauftraege?ansicht=monat");
    expect(await screen.findByText("Noch keine Daueraufträge")).toBeInTheDocument();
  });

  it("shows the month with financing payments even without any order", async () => {
    fakeApi({
      ...base,
      "GET /standing-orders": () => Response.json([]),
      "GET /standing-orders/overview": () =>
        Response.json({
          ...OVERVIEW,
          income: { items: [], total: 0 },
          costs: {
            items: [
              {
                financingId: 5,
                paymentKind: "installment",
                name: "Auto",
                kind: "expense",
                interval: "monthly",
                dueDate: "2026-11-15",
                amount: 25000,
                status: "planned",
              },
            ],
            total: 25000,
          },
          transfers: { items: [], total: 0 },
          recommendations: [],
          plannedChanges: [],
          errors: [],
        }),
    });
    renderAt("/dauerauftraege?ansicht=monat");
    const costs = await screen.findByRole("region", { name: "Kosten" });
    expect(
      within(within(costs).getByRole("table")).getByRole("link", { name: "Auto" }),
    ).toBeInTheDocument();
    expect(screen.queryByText("Noch keine Daueraufträge")).not.toBeInTheDocument();
  });

  it("says when a month has no items", async () => {
    fakeApi({
      ...base,
      "GET /standing-orders/overview": () =>
        Response.json({
          ...OVERVIEW,
          income: { items: [], total: 0 },
          costs: { items: [], total: 0 },
          transfers: { items: [], total: 0 },
          left: 0,
        }),
    });
    renderAt("/dauerauftraege?ansicht=monat&monat=2026-11");
    expect(await screen.findByText("Keine Ausführungen im November 2026.")).toBeInTheDocument();
  });
});

describe("all orders", () => {
  it("is what the page opens with; the month view has to be picked", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/dauerauftraege");
    expect(
      await screen.findByText("Alle Aufträge aller Konten, auch beendete"),
    ).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Monat" }));
    expect(await screen.findByRole("region", { name: "Kosten" })).toBeInTheDocument();
  });

  it("lists running orders and ended ones in a collapsible section", async () => {
    fakeApi(base);
    renderAt("/dauerauftraege?ansicht=alle");
    const ended = (await screen.findByText("Beendet (1)")).closest("details")!;
    expect(within(ended).getAllByText("Altvertrag")[0]).toBeInTheDocument();
    expect(within(ended).getAllByText("31.12.2025")[0]).toBeInTheDocument();
    const table = within(region("Ausgaben")).getByRole("table");
    expect(within(table).getByRole("link", { name: "Miete" })).toBeInTheDocument();
    expect(within(table).queryByText("Altvertrag")).not.toBeInTheDocument();
    expect(within(table).getAllByText("monatlich am 01.")[0]).toBeInTheDocument();
  });

  it("shows the orders and financings of every account at once, each with whether it is due this month", async () => {
    const api = fakeApi({
      ...base,
      "GET /standing-orders": () =>
        Response.json([
          ...ORDERS,
          summaryOf({
            id: 16,
            name: "Autoclub",
            account: { id: 2, name: "Tagesgeld" },
            interval: "yearly",
            anchorDate: "2026-03-10",
            currentAmount: 5400,
          }),
          summaryOf({
            id: 17,
            name: "Sparen",
            kind: "transfer",
            toAccount: { id: 5, name: "Depot" },
            currentAmount: 20000,
          }),
          summaryOf({
            id: 18,
            name: "Jahreskosten",
            kind: "transfer",
            toAccount: { id: 2, name: "Tagesgeld" },
            currentAmount: 4600,
          }),
        ]),
      "GET /accounts": () =>
        Response.json([
          ...ACCOUNTS,
          {
            id: 5,
            name: "Depot",
            kind: "brokerage",
            scope: "private",
            balance: 0,
            annualCostsReserve: false,
          },
        ]),
      "GET /financings": () =>
        Response.json([
          {
            id: 5,
            name: "Auto",
            account: { id: 1, name: "Girokonto" },
            category: { id: 20, main: "Wohnen" },
            principal: 1200000,
            interestRate: 3.99,
            installment: 25000,
            remainingToday: 900000,
            paidOff: false,
            firstDueDate: "2025-01-15",
            payoffDate: "2029-01-15",
            totalInterest: 120000,
            installmentsLeft: 26,
            assumed: false,
          },
          {
            id: 6,
            name: "Fernseher",
            account: { id: 1, name: "Girokonto" },
            principal: 120000,
            interestRate: 0,
            installment: 10000,
            remainingToday: 0,
            paidOff: true,
            firstDueDate: "2025-01-01",
            payoffDate: "2025-12-01",
            totalInterest: 0,
            installmentsLeft: 0,
            assumed: false,
          },
          {
            id: 7,
            name: "BAföG",
            account: { id: 1, name: "Girokonto" },
            principal: 790000,
            interestRate: 0,
            installment: 0,
            remainingToday: 790000,
            paidOff: false,
            firstDueDate: "2027-09-30",
            payoffDate: "2027-09-30",
            totalInterest: 0,
            installmentsLeft: 1,
            assumed: false,
          },
        ]),
    });
    renderAt("/dauerauftraege?konto=1&ansicht=alle");
    const table = within(await screen.findByRole("region", { name: "Ausgaben" })).getByRole(
      "table",
    );
    const transferTable = within(region("Überträge")).getByRole("table");

    const url = new URL(requestsTo(api, "GET", "/standing-orders")[0]!.url);
    expect(url.searchParams.has("accountId")).toBe(false);
    expect(screen.queryByLabelText("Konto")).not.toBeInTheDocument();

    const autoclub = within(table).getByRole("link", { name: "Autoclub" }).closest("tr")!;
    expect(within(autoclub).getByText("Tagesgeld")).toBeInTheDocument();
    expect(within(autoclub).getByText("nein, nächste 10.03.2027")).toBeInTheDocument();
    const miete = within(table).getByRole("link", { name: "Miete" }).closest("tr")!;
    expect(within(miete).getByText("Girokonto")).toBeInTheDocument();
    expect(within(miete).getByText("fällig 01.11.")).toBeInTheDocument();

    // A financing's installment is a monthly expense, linked to the financing; a paid-off one is under "Beendet"
    const auto = within(table).getByRole("link", { name: "Auto" }).closest("tr")!;
    expect(within(table).getByRole("link", { name: "Auto" })).toHaveAttribute(
      "href",
      "/finanzierungen/5",
    );
    expect(within(auto).getByText("Finanzierung")).toBeInTheDocument();
    expect(within(auto).getByText("fällig 15.11.")).toBeInTheDocument();
    expect(within(auto).getByText("15.01.2029")).toBeInTheDocument();
    expect(within(table).queryByText("Fernseher")).not.toBeInTheDocument();
    expect(screen.getByText("Beendet (2)")).toBeInTheDocument();
    // A one-off payment isn't a monthly cost
    expect(screen.queryByText("BAföG")).not.toBeInTheDocument();

    // Totals of the running orders and financings: Autoclub (yearly 54,00) counts as 4,50 a month, the car loan with
    // 250,00; the transfer to the brokerage comes off what's left; Spaßgeld to cash and the transfer to the
    // annual-costs reserve Tagesgeld (its costs are expenses already) don't; ended ones don't count
    const summary = region("Zusammenfassung");
    expect(within(summary).getByText(/^\+2\.850,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/^−1\.074,50/)).toBeInTheDocument();
    expect(within(summary).getByText(/^−200,00/)).toBeInTheDocument();
    expect(within(summary).getByText(/^1\.575,50/)).toBeInTheDocument();
    expect(within(summary).getByText(/\(10,00\s€ pro Monat\)/)).toBeInTheDocument();

    // Each row says what it counts as, with its monthly share when it isn't monthly
    const countsAs = (name: string) =>
      [table, transferTable]
        .flatMap((t) => within(t).queryAllByRole("link", { name }))[0]!
        .closest("tr")!
        .querySelector("td:last-child")!;
    expect(countsAs("Autoclub")).toHaveTextContent(/^AusgabeØ 4,50\s€ \/ Monat$/);
    expect(countsAs("Sparen")).toHaveTextContent(/^Übertrag$/);
    expect(countsAs("Spaßgeld")).toHaveTextContent(/^zum Ausgeben$/);
    expect(countsAs("Jahreskosten")).toHaveTextContent(/^jährl\. Kosten$/);
    expect(countsAs("Auto")).toHaveTextContent(/^Ausgabe$/);

    // Hovering a tag explains it; the legend lists every tag with its meaning
    expect(within(countsAs("Spaßgeld") as HTMLElement).getByText("zum Ausgeben")).toHaveAttribute(
      "title",
      expect.stringContaining("bleibt zum Ausgeben"),
    );
    const legend = within(summary).getByText("Legende").closest("details")!;
    expect(within(legend).getByText("jährl. Kosten").closest("div")).toHaveTextContent(
      /Konto für jährliche Kosten.*nicht abgezogen/,
    );
    expect(within(legend).getByText("zählt nicht")).toBeInTheDocument();

    // The breakdown lists every row of a bucket with its share, and the sum behind "Übrig"
    const breakdown = within(summary).getByText("Aufschlüsselung").closest("details")!;
    const transfers = within(breakdown).getByRole("list", { name: /^Überträge, abgezogen/ });
    expect(within(transfers).getByText("Sparen")).toBeInTheDocument();
    expect(within(transfers).queryByText("Spaßgeld")).not.toBeInTheDocument();
    const expenses = within(breakdown).getByRole("list", { name: /^Ausgaben/ });
    expect(within(expenses).getByText(/1 × 54,00\s€ im Jahr/)).toBeInTheDocument();
    expect(within(breakdown).getByRole("list", { name: /^Jährliche Kosten/ })).toHaveTextContent(
      "Jahreskosten",
    );
    expect(
      within(breakdown).getByText(
        /^Übrig: 2\.850,00\s€ − 1\.074,50\s€ − 200,00\s€ = 1\.575,50\s€$/,
      ),
    ).toBeInTheDocument();
    expect(within(summary).getByText(/^12\.894,00\s€ pro Jahr$/)).toBeInTheDocument();

    // All transfers add up to more than what the summary takes off
    expect(
      within(region("Überträge")).getByText(/^davon 200,00\s€ von „Übrig“ abgezogen$/),
    ).toBeInTheDocument();
  });

  it("names a planned change below the current amount", async () => {
    fakeApi({
      ...base,
      "GET /standing-orders": () =>
        Response.json([
          summaryOf({
            id: 11,
            name: "Miete",
            currentAmount: 82000,
            nextAmountChange: { validFrom: "2027-01-01", amount: 86000 },
          }),
          summaryOf({ id: 12, name: "Strom" }),
        ]),
    });
    renderAt("/dauerauftraege");
    const table = within(await screen.findByRole("region", { name: "Ausgaben" })).getByRole(
      "table",
    );
    const row = (name: string) => within(table).getByRole("link", { name }).closest("tr")!;
    expect(row("Miete")).toHaveTextContent(/−820,00\s€ab 01\.01\.2027: 860,00\s€/);
    expect(row("Strom")).not.toHaveTextContent(/ab \d/);
  });

  it("splits the list by kind and sorts within; the choice is remembered", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "GET /standing-orders": () =>
        Response.json([...ORDERS, summaryOf({ id: 16, name: "Autoclub", currentAmount: 5400 })]),
    });
    const { unmount } = renderAt("/dauerauftraege");
    const links = (name: string) =>
      within(within(region(name)).getByRole("table"))
        .getAllByRole("link")
        .map((link) => link.textContent);
    await screen.findByRole("region", { name: "Ausgaben" });
    expect(links("Ausgaben")).toEqual(["Autoclub", "Miete"]);
    expect(links("Einnahmen")).toEqual(["Gehalt"]);
    expect(links("Überträge")).toEqual(["Spaßgeld"]);

    await user.selectOptions(screen.getByLabelText("Sortieren nach"), "Höchster Betrag pro Monat");
    expect(links("Ausgaben")).toEqual(["Miete", "Autoclub"]);

    unmount();
    renderAt("/dauerauftraege");
    await screen.findByRole("region", { name: "Ausgaben" });
    expect(links("Ausgaben")).toEqual(["Miete", "Autoclub"]);
  });
});

describe("create", () => {
  it("hints at past executions and sends one Idempotency-Key per form", async () => {
    const user = userEvent.setup();
    let attempts = 0;
    const api = fakeApi({
      ...base,
      "POST /standing-orders": () => {
        attempts += 1;
        if (attempts === 1) throw new TypeError("Failed to fetch");
        return Response.json({ ...ORDER, id: 30, name: "Rundfunk" }, { status: 201 });
      },
    });
    renderAt("/dauerauftraege?ansicht=monat");
    await user.click(await screen.findByRole("button", { name: "Dauerauftrag anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Dauerauftrag anlegen" });

    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(within(sheet).getByText("Bitte eine Bezeichnung eingeben.")).toBeInTheDocument();
    expect(within(sheet).getByText("Kategorie fehlt. Bitte eine wählen.")).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/standing-orders")).toHaveLength(0);

    await user.type(within(sheet).getByLabelText("Bezeichnung"), "Rundfunk");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.selectOptions(within(sheet).getByLabelText("Intervall"), "quarterly");
    await user.type(within(sheet).getByLabelText("Betrag"), "55,08");
    const anchor = within(sheet).getByLabelText("Erste Ausführung");
    await user.clear(anchor);
    await user.type(anchor, "2026-01-15");
    expect(within(sheet).getByRole("note")).toHaveTextContent(
      "Ausführungen vor heute werden nicht gebucht. Die nächste am 15.01.2027 wird automatisch gebucht.",
    );

    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(await within(sheet).findByRole("alert")).toHaveTextContent(/kein doppelter Auftrag/);
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    expect(await screen.findByText("Dauerauftrag „Rundfunk“ angelegt.")).toBeInTheDocument();
    const posts = requestsTo(api, "POST", "/standing-orders");
    expect(posts).toHaveLength(2);
    expect(posts[0]!.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(posts[0]!.headers.get("Idempotency-Key")).toBe(posts[1]!.headers.get("Idempotency-Key"));
    expect(await posts[1]!.json()).toEqual({
      name: "Rundfunk",
      kind: "expense",
      accountId: 1,
      categoryId: 20,
      interval: "quarterly",
      anchorDate: "2026-01-15",
      amount: 5508,
    });
  });

  it("shows the server's message on the field", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "POST /standing-orders": () =>
        problem(422, "CATEGORY_ARCHIVED", "Die Kategorie „Wohnen“ ist archiviert."),
    });
    renderAt("/dauerauftraege?ansicht=monat");
    await user.click(await screen.findByRole("button", { name: "Dauerauftrag anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Dauerauftrag anlegen" });
    await user.type(within(sheet).getByLabelText("Bezeichnung"), "Miete");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.type(within(sheet).getByLabelText("Betrag"), "820");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(
      await within(sheet).findByText("Die Kategorie „Wohnen“ ist archiviert."),
    ).toBeInTheDocument();
    expect(within(sheet).getByLabelText("Kategorie")).toBeInvalid();
  });
});

describe("detail", () => {
  it("shows fixed fields, the amount history and the occurrences", async () => {
    fakeApi(base);
    renderAt("/dauerauftraege/11");
    expect(await screen.findByRole("heading", { name: "Miete" })).toBeInTheDocument();
    expect(
      screen.getByText("Ausgabe · Girokonto · monatlich am 01. · seit 01.01.2026"),
    ).toBeInTheDocument();
    expect(screen.getByText(/zum Ändern beenden und neu anlegen/i)).toBeInTheDocument();
    expect(screen.getByText("aktuell")).toBeInTheDocument();
    expect(screen.getByText("geplant", { selector: ".ff-tag" })).toBeInTheDocument();
    expect(screen.getByText("Geplant")).toBeInTheDocument();
    expect(screen.getByText("Vergangen")).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Miete, 01.10.2026: Aussetzen rückgängig machen" }),
    ).toBeInTheDocument();
  });

  it("adds an amount change with an Idempotency-Key", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /standing-orders/11/amounts": () => Response.json(ORDER, { status: 201 }),
    });
    renderAt("/dauerauftraege/11");
    await user.click(await screen.findByRole("button", { name: "Betragsänderung hinzufügen" }));
    const from = screen.getByLabelText("Gültig ab");
    expect(from).toHaveValue("2026-12-01");
    await user.clear(from);
    await user.type(from, "2027-03-01");
    await user.type(screen.getByLabelText("Neuer Betrag"), "880");
    await user.click(screen.getByRole("button", { name: "Betrag speichern" }));

    expect(
      await screen.findByText("Betragsänderung ab 01.03.2027 gespeichert."),
    ).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/standing-orders/11/amounts");
    expect(post!.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(await post!.json()).toEqual({ validFrom: "2027-03-01", amount: 88000 });
  });

  it("edits name and amount directly; the amount applies from the next execution", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PUT /standing-orders/11": () => Response.json({ ...ORDER, name: "Miete Wohnung" }),
    });
    renderAt("/dauerauftraege/11");
    const name = await screen.findByLabelText("Name");
    expect(name).toHaveValue("Miete");
    const amount = screen.getByLabelText("Betrag");
    expect(amount).toHaveValue("820,00");
    expect(screen.getByText("Gilt ab der nächsten Ausführung (01.12.2026)")).toBeInTheDocument();
    await user.clear(name);
    await user.type(name, "Miete Wohnung");
    await user.clear(amount);
    await user.type(amount, "850");
    await user.click(screen.getByRole("button", { name: "Speichern" }));

    expect(await screen.findByText("Gespeichert.")).toBeInTheDocument();
    const [put] = requestsTo(api, "PUT", "/standing-orders/11");
    expect(await put!.json()).toEqual({ name: "Miete Wohnung", amount: 85000, note: "Wohnung" });
  });

  it("sends neither name nor amount when they are unchanged", async () => {
    const user = userEvent.setup();
    const api = fakeApi({ ...base, "PUT /standing-orders/11": () => Response.json(ORDER) });
    renderAt("/dauerauftraege/11");
    await user.click(await screen.findByRole("button", { name: "Speichern" }));

    expect(await screen.findByText("Gespeichert.")).toBeInTheDocument();
    const [put] = requestsTo(api, "PUT", "/standing-orders/11");
    expect(await put!.json()).toEqual({ note: "Wohnung" });
  });

  it("ends an order on a chosen date", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /standing-orders/11/end": async (request) =>
        Response.json({ ...ORDER, ...(await request.clone().json()) }),
    });
    renderAt("/dauerauftraege/11");
    await user.click(await screen.findByRole("button", { name: "Beenden" }));
    const date = screen.getAllByLabelText("Letzte Ausführung")[0]!;
    expect(date).toHaveValue("2026-11-25");
    await user.clear(date);
    await user.type(date, "2026-12-31");
    await user.click(screen.getByRole("button", { name: "Beenden bestätigen" }));
    expect(
      await screen.findByText("Beendet: letzte Ausführung bis 31.12.2026."),
    ).toBeInTheDocument();
    expect(await requestsTo(api, "POST", "/standing-orders/11/end")[0]!.json()).toEqual({
      endDate: "2026-12-31",
    });
  });

  it("deletes only after a second click and shows the server's refusal", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "DELETE /standing-orders/11": () =>
        problem(409, "STANDING_ORDER_IN_USE", "Der Dauerauftrag hat Buchungen. Bitte beenden."),
    });
    renderAt("/dauerauftraege/11");
    await user.click(await screen.findByRole("button", { name: "Löschen" }));
    expect(requestsTo(api, "DELETE", "/standing-orders/11")).toHaveLength(0);
    await user.click(screen.getByRole("button", { name: "Wirklich löschen?" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Der Dauerauftrag hat Buchungen. Bitte beenden.",
    );
  });

  it("goes back to the list after a delete", async () => {
    const user = userEvent.setup();
    fakeApi({ ...base, "DELETE /standing-orders/11": () => new Response(null, { status: 204 }) });
    renderAt("/dauerauftraege/11");
    await user.click(await screen.findByRole("button", { name: "Löschen" }));
    await user.click(screen.getByRole("button", { name: "Wirklich löschen?" }));
    expect(await screen.findByText("Dauerauftrag „Miete“ gelöscht.")).toBeInTheDocument();
  });
});

describe("capture off (WP-53)", () => {
  const off = { ...base, "GET /system/info": () => systemInfo(false) };

  it("shows the plan without skip or undo buttons and says why", async () => {
    fakeApi(off);
    renderAt("/dauerauftraege?ansicht=monat");
    await screen.findByRole("region", { name: "Zusammenfassung" });
    expect(
      await screen.findByText(/Daueraufträge und Finanzierungen sind deshalb/),
    ).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /aussetzen/i })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /rückgängig/ })).not.toBeInTheDocument();
  });

  it("shows no booking start and no occurrence buttons in the detail", async () => {
    fakeApi(off);
    renderAt("/dauerauftraege/11");
    expect(await screen.findByText("—, Erfassung aus")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /rückgängig/ })).not.toBeInTheDocument();
  });
});

describe("origin in the booking list", () => {
  it("badges produced bookings and links the order in the edit panel", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "GET /bookings": () =>
        Response.json({
          items: [
            booking({ id: 501, date: "2026-11-01", amount: 82000, note: "Miete" }),
            booking({ id: 502, note: "Wocheneinkauf" }),
          ],
        }),
      "GET /standing-orders/origins": () =>
        Response.json([
          {
            bookingId: 501,
            standingOrderId: 11,
            standingOrderName: "Miete",
            dueDate: "2026-11-01",
          },
        ]),
    });
    renderAt("/buchungen");
    const list = await screen.findByRole("list");
    expect(await within(list).findByText("Dauerauftrag")).toBeInTheDocument();
    expect(within(list).getAllByText("Dauerauftrag")).toHaveLength(1);
    const url = new URL(requestsTo(api, "GET", "/standing-orders/origins")[0]!.url);
    expect(url.searchParams.getAll("bookingIds").sort()).toEqual(["501", "502"]);

    await user.click(within(list).getAllByRole("button", { name: /Lebensmittel/ })[0]!);
    const sheet = await screen.findByRole("dialog", { name: "Buchung bearbeiten" });
    expect(
      within(sheet).getByRole("link", { name: "Miete › Ausführung 01.11.2026" }),
    ).toHaveAttribute("href", "/dauerauftraege/11");
  });
});
