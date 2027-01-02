import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type {
  Financing,
  FinancingPayment,
  FinancingPreview,
  FinancingSummary,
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

const payment = (
  partial: Partial<FinancingPayment> & Pick<FinancingPayment, "dueDate">,
): FinancingPayment => ({
  kind: "installment",
  payment: 30000,
  interest: 1000,
  principal: 29000,
  remaining: 100000,
  status: "planned",
  assumed: false,
  last: false,
  balloon: false,
  ...partial,
});

/** Fictional car financing with a balloon payment, running since 2026. */
const AUTO_SUMMARY: FinancingSummary = {
  id: 1,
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
  balloon: payment({ dueDate: "2029-01-15", payment: 600000, balloon: true, last: true }),
  assumed: false,
};

/** Fictional mortgage with an assumed follow-up rate from 2031. */
const HOUSE_SUMMARY: FinancingSummary = {
  id: 2,
  name: "Baufinanzierung",
  account: { id: 1, name: "Girokonto" },
  principal: 30000000,
  interestRate: 3.6,
  installment: 120000,
  remainingToday: 29000000,
  paidOff: false,
  firstDueDate: "2025-04-01",
  payoffDate: "2055-03-01",
  totalInterest: 15000000,
  installmentsLeft: 340,
  fixedRateEnd: "2030-12-01",
  assumedRate: 4,
  assumed: true,
  hasExtraPayments: true,
};

const OLD_SUMMARY: FinancingSummary = {
  id: 3,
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
};

const HOUSE: Financing = {
  ...HOUSE_SUMMARY,
  firstDueDate: "2026-10-01",
  bookFrom: "2026-10-01",
  nextPayment: payment({ dueDate: "2026-12-01", payment: 120000 }),
  remainingAtFixedRateEnd: 27000000,
  terms: [
    { validFrom: "2026-10-01", interestRate: 3.6, installment: 120000, assumed: false },
    { validFrom: "2031-01-01", interestRate: 4, installment: 120000, assumed: true },
  ],
  extraPayments: [{ dueDate: "2027-06-15", fromPlan: false, amount: 500000, status: "planned" }],
  balanceChecks: [],
};

/** Short schedule (two years, both open): booked, skipped, extra, assumed. */
const SCHEDULE: FinancingPayment[] = [
  payment({ dueDate: "2026-10-01", status: "booked", bookingId: 700, remaining: 29950000 }),
  payment({ dueDate: "2026-11-01", status: "skipped", remaining: 29990000 }),
  payment({ dueDate: "2026-12-01", remaining: 29900000 }),
  payment({
    dueDate: "2027-06-15",
    kind: "extra",
    payment: 500000,
    interest: 0,
    principal: 500000,
    remaining: 29400000,
  }),
  payment({ dueDate: "2027-07-01", assumed: true, remaining: 0, last: true }),
];

const base = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
  "GET /financings": () => Response.json([AUTO_SUMMARY, HOUSE_SUMMARY, OLD_SUMMARY]),
  "GET /financings/2": () => Response.json(HOUSE),
  "GET /financings/2/schedule": () => Response.json(SCHEDULE),
};

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 25, 12));
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("list", () => {
  it("shows rate, remaining debt, progress and end; paid-off ones collapsed", async () => {
    fakeApi(base);
    renderAt("/finanzierungen");

    const table = await screen.findByRole("table", { name: "Laufende Finanzierungen" });
    const auto = within(table).getByRole("link", { name: "Auto" }).closest("tr")!;
    expect(auto).toHaveTextContent("3,990 % · mit Schlussrate");
    expect(auto).toHaveTextContent("250,00");
    expect(auto).toHaveTextContent("9.000,00");
    expect(within(auto).getByRole("img", { name: /^25\s%\sgetilgt$/ })).toBeInTheDocument();
    expect(auto).toHaveTextContent("15.01.2029Schlussrate");

    const house = within(table).getByRole("link", { name: "Baufinanzierung" }).closest("tr")!;
    expect(house).toHaveTextContent("Sondertilgung geplant");
    expect(house).toHaveTextContent("Zinsbindung bis 01.12.2030");
    expect(house).toHaveTextContent("danach Annahme 4,000 %");

    expect(within(table).queryByText("Fernseher")).not.toBeInTheDocument();
    expect(screen.getByText("Abbezahlt (1)").closest("details")).not.toHaveAttribute("open");
  });

  it("shows the empty state with a create button", async () => {
    const user = userEvent.setup();
    fakeApi({ ...base, "GET /financings": () => Response.json([]) });
    renderAt("/finanzierungen");

    expect(await screen.findByText("Noch keine Finanzierungen")).toBeInTheDocument();
    const buttons = screen.getAllByRole("button", { name: "Finanzierung anlegen" });
    expect(buttons).toHaveLength(2);
    await user.click(buttons[1]!);
    expect(await screen.findByRole("dialog", { name: "Finanzierung anlegen" })).toBeInTheDocument();
  });
});

describe("create", () => {
  it("shows a live preview and creates with an Idempotency-Key", async () => {
    const user = userEvent.setup();
    const preview: FinancingPreview = {
      payments: 36,
      installment: 25000,
      lastPayment: payment({
        dueDate: "2029-12-15",
        payment: 600000,
        balloon: true,
        last: true,
        remaining: 0,
      }),
      totalInterest: 98765,
      payoffDate: "2029-12-15",
      assumed: false,
    };
    const api = fakeApi({
      ...base,
      "POST /financings/preview": () => Response.json(preview),
      "POST /financings": () =>
        Response.json({ ...HOUSE, id: 9, name: "Auto Neu" }, { status: 201 }),
    });
    renderAt("/finanzierungen");
    await user.click(await screen.findByRole("button", { name: "Finanzierung anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Finanzierung anlegen" });

    expect(within(sheet).getByRole("note")).toHaveTextContent(
      "Läuft die Rate schon als Dauerauftrag? Den bitte beenden.",
    );
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(within(sheet).getByText("Bitte einen Namen eingeben.")).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/financings")).toHaveLength(0);

    await user.type(within(sheet).getByLabelText("Name"), "Auto Neu");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.type(within(sheet).getByLabelText("Darlehensbetrag"), "20.000");
    await user.type(within(sheet).getByLabelText("Sollzins p. a."), "3,99");
    await user.type(within(sheet).getByLabelText("Monatliche Rate"), "250");
    await user.type(within(sheet).getByLabelText("Erste Rate"), "2027-01-15");
    await user.type(within(sheet).getByLabelText("Schlussrate am"), "2029-12-15");

    const box = within(sheet).getByRole("region", { name: "Vorschau" });
    expect(await within(box).findByText("15.12.2029")).toBeInTheDocument();
    expect(box).toHaveTextContent("Schlussrate6.000,00");
    expect(box).toHaveTextContent("Zinsen gesamt987,65");
    const previewBody = await requestsTo(api, "POST", "/financings/preview").at(-1)!.json();
    expect(previewBody).toMatchObject({
      principal: 2000000,
      interestRate: 3.99,
      installment: 25000,
    });

    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(await screen.findByText("Finanzierung „Auto Neu“ angelegt.")).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/financings");
    expect(post!.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(await post!.json()).toEqual({
      name: "Auto Neu",
      accountId: 1,
      categoryId: 20,
      principal: 2000000,
      interestRate: 3.99,
      installment: 25000,
      firstDueDate: "2027-01-15",
      lastDueDate: "2029-12-15",
    });
  });

  it("creates a one-off payment with just amount and date", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /financings": () => Response.json({ ...HOUSE, id: 9, name: "BAföG" }, { status: 201 }),
    });
    renderAt("/finanzierungen");
    await user.click(await screen.findByRole("button", { name: "Finanzierung anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Finanzierung anlegen" });
    await user.click(within(sheet).getByRole("button", { name: "Einmalzahlung" }));
    expect(within(sheet).queryByLabelText("Monatliche Rate")).not.toBeInTheDocument();

    await user.type(within(sheet).getByLabelText("Name"), "BAföG");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.type(within(sheet).getByLabelText("Betrag"), "7.900");
    await user.type(within(sheet).getByLabelText("Fällig am"), "2027-09-30");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    expect(await screen.findByText("Finanzierung „BAföG“ angelegt.")).toBeInTheDocument();
    expect(await requestsTo(api, "POST", "/financings")[0]!.json()).toMatchObject({
      principal: 790000,
      installment: 0,
      interestRate: 0,
      firstDueDate: "2027-09-30",
      lastDueDate: "2027-09-30",
    });
  });

  it("puts a server rule violation on its field", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "POST /financings/preview": () =>
        problem(422, "INSTALLMENT_TOO_LOW", "Die Rate deckt die Zinsen nicht."),
      "POST /financings": () =>
        problem(422, "INSTALLMENT_TOO_LOW", "Die Rate deckt die Zinsen nicht."),
    });
    renderAt("/finanzierungen");
    await user.click(await screen.findByRole("button", { name: "Finanzierung anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Finanzierung anlegen" });
    await user.type(within(sheet).getByLabelText("Name"), "Kredit");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.type(within(sheet).getByLabelText("Darlehensbetrag"), "10.000");
    await user.type(within(sheet).getByLabelText("Sollzins p. a."), "12");
    await user.type(within(sheet).getByLabelText("Monatliche Rate"), "50");
    await user.type(within(sheet).getByLabelText("Erste Rate"), "2027-01-01");

    const box = within(sheet).getByRole("region", { name: "Vorschau" });
    expect(await within(box).findByText("Die Rate deckt die Zinsen nicht.")).toBeInTheDocument();
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    await waitFor(() =>
      expect(within(sheet).getByLabelText("Monatliche Rate")).toHaveAttribute(
        "aria-invalid",
        "true",
      ),
    );
  });
});

describe("one-off payment", () => {
  const due = payment({
    dueDate: "2027-09-30",
    payment: 790000,
    interest: 0,
    principal: 790000,
    remaining: 0,
    last: true,
    balloon: true,
  });
  const BAFOEG: Financing = {
    ...OLD_SUMMARY,
    id: 7,
    name: "BAföG",
    principal: 790000,
    installment: 0,
    remainingToday: 790000,
    paidOff: false,
    firstDueDate: "2027-09-30",
    lastDueDate: "2027-09-30",
    payoffDate: "2027-09-30",
    installmentsLeft: 1,
    bookFrom: "2026-11-25",
    balloon: due,
    nextPayment: due,
    terms: [{ validFrom: "2027-09-30", interestRate: 0, installment: 0, assumed: false }],
    extraPayments: [],
    balanceChecks: [],
  };

  it("is shown as such in list and detail, without rate, terms and chart", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "GET /financings": () => Response.json([BAFOEG]),
      "GET /financings/7": () => Response.json(BAFOEG),
      "GET /financings/7/schedule": () => Response.json([due]),
    });
    renderAt("/finanzierungen");
    const table = await screen.findByRole("table", { name: "Laufende Finanzierungen" });
    const link = within(table).getByRole("link", { name: "BAföG" });
    expect(link.closest("tr")).toHaveTextContent("Einmalzahlung");
    expect(link.closest("tr")).toHaveTextContent("einmalig");
    expect(link.closest("tr")).toHaveTextContent("30.09.2027fällig");

    await user.click(link);
    const plan = await screen.findByRole("table", { name: "Ratenübersicht 2027" });
    expect(within(plan).getByText("Einmalzahlung")).toBeInTheDocument();
    expect(screen.getByText("Nächste Zahlung").closest(".app-fin-figure")).toHaveTextContent(
      "7.900,00",
    );
    expect(screen.queryByRole("table", { name: "Konditionen" })).not.toBeInTheDocument();
    expect(screen.queryByText("Schlussrate")).not.toBeInTheDocument();
  });
});

describe("detail", () => {
  it("shows summary, assumption and the schedule with highlighted rows", async () => {
    fakeApi(base);
    renderAt("/finanzierungen/2");

    expect(await screen.findByRole("heading", { name: "Baufinanzierung" })).toBeInTheDocument();
    expect(screen.getByText("Restschuld heute").closest(".app-fin-figure")).toHaveTextContent(
      "290.000,00",
    );
    expect(screen.getByText("Nächste Rate").closest(".app-fin-figure")).toHaveTextContent(
      /1\.200,00\s€am 01\.12\.2026/,
    );
    expect(
      screen.getByText(/Ab 01\/2031 mit angenommenem Anschlusszins von 4,000/),
    ).toBeInTheDocument();
    expect(screen.getByTestId("assumed-line")).toBeInTheDocument();

    const terms = screen.getByRole("table", { name: "Konditionen" });
    expect(within(terms).getAllByRole("row")[2]).toHaveTextContent("01.01.2031Annahme4,000 %");

    const plan2026 = await screen.findByRole("table", { name: "Ratenübersicht 2026" });
    const rows = within(plan2026).getAllByRole("row");
    expect(rows[1]).toHaveTextContent("gebucht");
    expect(rows[2]).toHaveClass("app-so-struck");
    expect(rows[2]).toHaveTextContent("ausgesetzt");
    const plan2027 = screen.getByRole("table", { name: "Ratenübersicht 2027" });
    const extra = within(plan2027).getByText("Sondertilgung").closest("tr")!;
    expect(extra).toHaveClass("app-fin-row--extra");
    const assumed = within(plan2027).getByText("Letzte Rate").closest("tr")!;
    expect(assumed).toHaveClass("app-fin-row--assumed");
    expect(within(assumed).getByText("Annahme")).toBeInTheDocument();
  });

  it("collapses a year and opens it again", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/finanzierungen/2");
    const head = await screen.findByRole("button", { name: /^▾ 2026/ });
    expect(head).toHaveAttribute("aria-expanded", "true");
    await user.click(head);
    expect(screen.queryByRole("table", { name: "Ratenübersicht 2026" })).not.toBeInTheDocument();
    await user.click(head);
    expect(screen.getByRole("table", { name: "Ratenübersicht 2026" })).toBeInTheDocument();
  });

  it("skips a booked payment only after a second click, and undoes a skip", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PUT /financings/2/payments/2026-10-01/installment/skip": () =>
        Response.json(payment({ dueDate: "2026-10-01", status: "skipped" })),
      "DELETE /financings/2/payments/2026-11-01/installment/skip": () =>
        Response.json(payment({ dueDate: "2026-11-01", status: "booked", bookingId: 701 })),
    });
    renderAt("/finanzierungen/2");
    await screen.findByRole("table", { name: "Ratenübersicht 2026" });
    const scheduleCalls = requestsTo(api, "GET", "/financings/2/schedule").length;

    await user.click(screen.getByRole("button", { name: "Baufinanzierung, 01.10.2026 aussetzen" }));
    expect(
      requestsTo(api, "PUT", "/financings/2/payments/2026-10-01/installment/skip"),
    ).toHaveLength(0);
    await user.click(
      screen.getByRole("button", {
        name: "Baufinanzierung, 01.10.2026: aussetzen, die Buchung wird gelöscht",
      }),
    );
    expect(await screen.findByText("Baufinanzierung, 01.10.2026: ausgesetzt.")).toBeInTheDocument();
    await waitFor(() =>
      expect(requestsTo(api, "GET", "/financings/2/schedule").length).toBeGreaterThan(
        scheduleCalls,
      ),
    );

    await user.click(
      screen.getByRole("button", {
        name: "Baufinanzierung, 01.11.2026: Aussetzen rückgängig machen",
      }),
    );
    expect(
      await screen.findByText("Baufinanzierung, 01.11.2026: wieder aktiv und gebucht."),
    ).toBeInTheDocument();
  });

  it("deletes only after a second click and shows the server's refusal", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "DELETE /financings/2": () =>
        problem(409, "FINANCING_IN_USE", "Die Finanzierung hat schon gebuchte Raten."),
    });
    renderAt("/finanzierungen/2");
    await user.click(await screen.findByRole("button", { name: "Löschen" }));
    await user.click(screen.getByRole("button", { name: "Wirklich löschen?" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Die Finanzierung hat schon gebuchte Raten.",
    );
  });
});

describe("origin in the booking list", () => {
  it("badges a financing payment and links the financing in the edit panel", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "GET /bookings": () =>
        Response.json({
          items: [
            booking({ id: 700, date: "2026-10-01", amount: 120000, note: "Baufinanzierung" }),
          ],
        }),
      "GET /standing-orders/origins": () =>
        Response.json([
          {
            bookingId: 700,
            dueDate: "2026-10-01",
            financingId: 2,
            financingName: "Baufinanzierung",
            paymentKind: "installment",
          },
        ]),
    });
    renderAt("/buchungen");
    const list = await screen.findByRole("list");
    expect(await within(list).findByText("Finanzierung")).toBeInTheDocument();
    await user.click(within(list).getAllByRole("button", { name: /Lebensmittel/ })[0]!);
    const sheet = await screen.findByRole("dialog", { name: "Buchung bearbeiten" });
    expect(
      within(sheet).getByRole("link", { name: "Baufinanzierung › Rate 01.10.2026" }),
    ).toHaveAttribute("href", "/finanzierungen/2");
  });
});
