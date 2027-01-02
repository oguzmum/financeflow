import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { describe, expect, it } from "vitest";
import { App } from "../../App";
import type {
  Account,
  ActiveRepaymentPlan,
  FinancingSummary,
  RepaymentComparison,
  RepaymentPlan,
  RepaymentScenario,
  RepaymentSettings,
  StandingOrderSummary,
} from "../../api/types";
import { ACCOUNTS, TREES, fakeApi, problem, requestsTo, systemInfo } from "../../test/fakeApi";
import { budgets } from "./budget";
import { payoffGoal, planLine, savingSteps } from "./activePlan";
import {
  financingEnd,
  parseChoice,
  parseSettings,
  planText,
  savingsGoals,
  savingsPlan,
  settingsForm,
} from "./repaymentPlan";

const DEPOT: Account = {
  id: 7,
  name: "Musterdepot",
  kind: "brokerage",
  scope: "private",
  balance: 900000,
  annualCostsReserve: false,
};

/** Fictional loans. */
const LOAN: FinancingSummary = {
  id: 5,
  name: "Kredit",
  account: { id: 1, name: "Girokonto" },
  principal: 1200000,
  interestRate: 4,
  installment: 25000,
  remainingToday: 900000,
  paidOff: false,
  firstDueDate: "2025-01-15",
  payoffDate: "2098-01-15",
  totalInterest: 120000,
  installmentsLeft: 26,
  assumed: false,
  balloon: {
    dueDate: "2098-01-15",
    kind: "installment",
    payment: 600000,
    interest: 1000,
    principal: 599000,
    remaining: 0,
    status: "planned",
    assumed: false,
    last: true,
    balloon: true,
  },
};
const ONE_OFF: FinancingSummary = { ...LOAN, id: 6, name: "Einmal", installment: 0 };

const SETTINGS: RepaymentSettings = {
  mainAccountId: 1,
  monthlyAmount: 50000,
  reserveAccountId: 2,
  reserveTarget: 300000,
  savingsAccountId: 2,
  depotAccountId: 7,
  savingsShare: 15000,
  livingCosts: 47000,
  spendingAccountId: 3,
  returnPermille: 50,
  gainsTaxPermille: 185,
  savingsPermille: 20,
  feePermille: 10,
  loanPermille: 60,
  loanMonths: 48,
};

/** Giro, savings and depot; no tax, no other debts. */
const point = (date: string, wealth: number, debt: number) => ({
  date,
  wealth,
  balances: [100000, wealth + debt - 100000, 0],
  gainsTax: 0,
  debt,
  otherDebts: 0,
  newLoan: 0,
});

const scenario = (partial: Partial<RepaymentScenario>): RepaymentScenario => ({
  kind: "finance",
  wealth: 1000000,
  differenceToBest: 0,
  closeToBest: true,
  finalPayment: 600000,
  newLoan: 0,
  newLoanInstallment: 0,
  newLoanInterest: 0,
  interest: 40000,
  fees: 0,
  saleTax: 0,
  savingsMonthly: 15000,
  payoffDate: "2098-01-15",
  extraPayments: [],
  phases: [
    {
      from: "2097-01-01",
      to: "2097-03-31",
      transfers: [{ purpose: "reserve", accountId: 2, amount: 50000 }],
    },
    {
      from: "2097-04-01",
      to: "2098-01-31",
      transfers: [
        { purpose: "one_off", financingId: 6, accountId: 2, amount: 20000 },
        { purpose: "financing", financingId: 5, accountId: 2, amount: 10000 },
        { purpose: "other", accountId: 7, amount: 35000 },
      ],
    },
    {
      from: "2098-02-01",
      to: "2098-06-30",
      transfers: [{ purpose: "other", accountId: 7, amount: 1 }],
    },
  ],
  oneOffs: [
    {
      financingId: 6,
      name: "Einmal",
      dueDate: "2098-01-15",
      amount: 200000,
      saved: 200000,
      funding: "save",
      fundingAccountId: 2,
    },
  ],
  overdrafts: [],
  months: [],
  course: [
    point("2096-12-10", 500000, 900000),
    point("2098-01-31", 990000, 0),
    point("2098-06-30", 1000000, 0),
  ],
  ...partial,
});

const RESULT: RepaymentComparison = {
  horizon: "2098-06-30",
  best: "once",
  transfersToday: [
    { accountId: 2, amount: 50000 },
    { accountId: 7, amount: 15000 },
  ],
  mainMonthly: -2500,
  accountIds: [1, 2, 7],
  scenarios: [
    scenario({ wealth: 900000, differenceToBest: -100000, closeToBest: false, newLoan: 400000 }),
    scenario({
      kind: "save",
      wealth: 940000,
      savingsMonthly: 45800,
      differenceToBest: -60000,
      closeToBest: false,
      newLoan: 12300,
      overdrafts: [{ accountId: 1, date: "2097-03-31", balance: -100 }],
    }),
    scenario({
      kind: "once",
      extraPayments: [
        {
          date: "2097-02-10",
          amount: 200000,
          fee: 2000,
          fromSavings: 0,
          fromSource: 202000,
          fromMain: 0,
        },
      ],
    }),
  ],
};

const PLAN: RepaymentPlan = {
  financingId: 5,
  scenario: "once",
  choice: { sourceAccountId: 7, onceAmount: 200000, onceDate: "2097-02-10", yearlyAmount: 0 },
};

const order = (partial: Partial<StandingOrderSummary>): StandingOrderSummary => ({
  id: 1,
  name: "Gehalt",
  kind: "income",
  account: { id: 1, name: "Girokonto" },
  interval: "monthly",
  anchorDate: "2090-01-01",
  ended: false,
  currentAmount: 200000,
  ...partial,
});
/** From June 2097 on the insurance takes 100 € more per month than before. */
const ORDERS = [
  order({}),
  order({ id: 2, name: "Miete", kind: "expense", currentAmount: 60000 }),
  order({
    id: 3,
    name: "Versicherung",
    kind: "expense",
    interval: "yearly",
    anchorDate: "2097-06-15",
    currentAmount: 120000,
  }),
  order({ id: 5, name: "Beendet", kind: "expense", ended: true, currentAmount: 999 }),
  order({ id: 4, name: "Kino", kind: "expense", account: { id: 3, name: "Bar" } }),
];

const base = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json([...ACCOUNTS, DEPOT]),
  "GET /categories": () => Response.json(TREES),
  "GET /financings": () => Response.json([LOAN, ONE_OFF]),
  "GET /standing-orders": () => Response.json(ORDERS),
  "GET /repayment-plans": () => Response.json([]),
  "GET /repayment-plan": () => Response.json({}),
  "GET /repayment-settings": () =>
    Response.json({ settings: SETTINGS, suggestion: { sourceAccountId: 7 }, fundings: [] }),
  "PUT /repayment-settings": () =>
    Response.json({ settings: SETTINGS, suggestion: {}, fundings: [] }),
  "POST /repayment-plans/5/comparison": () => Response.json(RESULT),
  "PUT /repayment-plans/5": () => Response.json(PLAN),
  "DELETE /repayment-plans/5": () => new Response(null, { status: 204 }),
};

function renderAt(path: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

/** Insurance due in March: the reserve is full then, and the one-off payment takes over. */
const MONTHS: RepaymentScenario["months"] = [
  {
    month: "2097-02-01",
    pots: [
      { purpose: "reserve", accountId: 2, amount: 40000, balance: 290000 },
      { purpose: "one_off", financingId: 6, accountId: 2, amount: 0, balance: 0 },
      { purpose: "other", accountId: 3, amount: 30000, balance: 1234 },
      { purpose: "other", accountId: 4, amount: 20000, balance: 120000 },
    ],
    left: 5330,
    annualCosts: 0,
  },
  {
    month: "2097-03-01",
    pots: [
      { purpose: "reserve", accountId: 2, amount: 0, balance: 300000 },
      { purpose: "one_off", financingId: 6, accountId: 2, amount: 40000, balance: 40000 },
      { purpose: "other", accountId: 3, amount: 30000, balance: 1234 },
      { purpose: "other", accountId: 4, amount: 20000, balance: 21000 },
    ],
    left: 5330,
    annualCosts: 119000,
  },
];
const WITH_MONTHS: RepaymentComparison = {
  ...RESULT,
  scenarios: RESULT.scenarios.map((s) => ({ ...s, months: MONTHS })),
};

/** The plan in force: once 2.000 €, and the one-off payment is saved up. */
const planned = {
  ...base,
  "GET /repayment-plans": () => Response.json([PLAN]),
  "GET /repayment-plan": () =>
    Response.json({
      active: {
        plan: PLAN,
        settings: SETTINGS,
        fundings: [],
        scenario: WITH_MONTHS.scenarios[2],
        transfersToday: RESULT.transfersToday,
        accountIds: RESULT.accountIds,
      },
    }),
};

describe("repayment plan", () => {
  it("is created above the financings, compares and saves a scenario", async () => {
    const user = userEvent.setup();
    const api = fakeApi(base);
    renderAt("/finanzierungen");
    await user.click(await screen.findByRole("link", { name: "Tilgungsplan erstellen" }));

    const financing = await screen.findByLabelText("Finanzierung");
    expect(within(financing).getAllByRole("option")).toHaveLength(1); // no one-off payment
    await user.type(screen.getByLabelText("Einmal tilgen", { selector: "input" }), "2.000");
    await user.clear(screen.getByLabelText("Am"));
    await user.type(screen.getByLabelText("Am"), "2097-02-10");

    const table = await screen.findByRole("table", { name: "Szenarien" });
    const best = within(table).getByRole("columnheader", { name: /Höchstes Vermögen/ });
    expect(best).toHaveTextContent("Einmal tilgen");
    const wealth = within(table).getByText("Vermögen Juni 2098, nach Steuern").closest("tr")!;
    expect(wealth).toHaveTextContent("9.000,00");
    expect(wealth).toHaveTextContent("10.000,00");

    expect(
      screen.getByText(/„Einmal tilgen“ liegt vorn, 600,00.€ vor „Ansparen“/),
    ).toBeInTheDocument();
    // what is there today, not reduced by the debt of 9.000 €
    expect(screen.getByText("Dein Vermögen heute").closest(".ff-card")).toHaveTextContent(
      /14\.000,00/,
    );

    const once = screen.getByRole("article", { name: "Einmal tilgen" });
    await waitFor(() =>
      expect(within(once).getByRole("button", { name: "Aktivieren" })).toBeEnabled(),
    );
    await user.click(within(once).getByRole("button", { name: "Aktivieren" }));
    const changes = await screen.findByRole("table", { name: "Das ändert sich" });
    expect(within(changes).getByText("Sondertilgungen").closest("tr")).toHaveTextContent(
      /–1 × zusammen 2\.000,00/,
    );
    expect(requestsTo(api, "PUT", "/repayment-plans/5")).toHaveLength(0); // only a preview so far
    await user.click(screen.getByRole("button", { name: "Jetzt aktivieren" }));
    expect(await screen.findByText(/^Aktiviert\./)).toBeInTheDocument();
    expect(await requestsTo(api, "PUT", "/repayment-plans/5")[0]!.json()).toEqual({
      scenario: "once",
      settings: SETTINGS,
      choice: { onceAmount: 200000, yearlyAmount: 0, onceDate: "2097-02-10", sourceAccountId: 7 },
      fundings: [],
    });
    // nothing about the assumptions changed, so nothing was saved on its own
    expect(requestsTo(api, "PUT", "/repayment-settings")).toHaveLength(0);
  });

  it("shows what to set aside per period and what doesn't work out", async () => {
    fakeApi(base);
    renderAt("/finanzierungen/tilgungsplan?finanzierung=5");
    const save = await screen.findByRole("article", { name: "Ansparen" });
    expect(screen.getByText(/automatisch: höchstens 458,00.€ für „Ansparen“/)).toBeInTheDocument();
    const table = screen.getByRole("table", { name: "Szenarien" });
    expect(
      within(table)
        .getByText(/^Für die Finanzierung zurücklegen/)
        .closest("tr"),
    ).toHaveTextContent("458,00");
    const amounts = screen.getByRole("table", { name: "Sparbeträge pro Monat" });
    await within(amounts).findByText("Bleibt übrig");
    expect(
      within(amounts)
        .getAllByRole("columnheader")
        .map((h) => h.textContent),
    ).toEqual([
      "Zeitraum",
      "Musterdepot",
      "Einmal",
      "Notgroschen",
      "Kredit",
      "Zusammen",
      "Ausgaben",
      "Raten",
      "Pauschale",
      "Bleibt übrig",
    ]);
    const [, now, , later] = within(amounts).getAllByRole("row");
    expect(now).toHaveTextContent(
      /^Heute150,00.€–500,00.€–650,00.€600,00.€250,00.€470,00.€30,00.€$/,
    );
    expect(later).toHaveTextContent(
      /^April 2097 bis Januar 2098350,00.€200,00.€–100,00.€650,00.€700,00.€250,00.€470,00.€−70,00.€$/,
    );
    expect(within(amounts).getAllByRole("row")).toHaveLength(4); // not the months of the new loan
    await userEvent.selectOptions(screen.getByLabelText("Szenario"), "Finanzieren");
    expect(screen.getByRole("list", { name: "Sparziele" })).toHaveTextContent(
      /finanzierst du weiter: 4\.000,00/,
    );
    expect(within(save).getByText("Girokonto rutscht im März 2097 ins Minus.")).toBeInTheDocument();
    expect(within(save).getByText(/Für die Schlussrate fehlen am Ende 123,00/)).toBeInTheDocument();
    expect(screen.getByText(/Kredit endet im Januar 2098/)).toBeInTheDocument();
    const finance = screen.getByRole("article", { name: "Finanzieren" });
    expect(within(finance).queryByRole("list", { name: "Hinweise" })).not.toBeInTheDocument();
  });

  it("checks the amounts against income and costs of the tightest month", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/finanzierungen/tilgungsplan");
    const table = await screen.findByRole("table", { name: "Rechnung pro Monat" });
    // 2.000 − 600 − 100 − 250 − 470 − 650
    expect(screen.getByText("Nein, das ist zu viel.").closest("p")).toHaveTextContent(
      /Juni 2097\) fehlen auf Girokonto 70,00/,
    );
    const left = within(table).getByText("= Bleibt übrig").closest("tr");
    expect(left).toHaveTextContent(/30,00.€180,00.€−70,00.€$/);
    expect(within(table).getByText("Versicherung (anteilig)").closest("tr")).toHaveTextContent(
      /––100,00.€$/,
    );
    expect(within(table).queryByText("Kino")).not.toBeInTheDocument(); // paid from another account
    await user.click(screen.getByRole("button", { name: "Einzelne Posten ausblenden" }));
    expect(within(table).queryByText("Miete")).not.toBeInTheDocument();
  });

  it("calls no winner when scenarios are practically equal", async () => {
    const [finance, save, once] = RESULT.scenarios;
    fakeApi({
      ...base,
      "POST /repayment-plans/5/comparison": () =>
        Response.json({
          ...RESULT,
          scenarios: [
            { ...finance, wealth: 995500, differenceToBest: -4500, closeToBest: true },
            save,
            once,
          ],
        }),
    });
    renderAt("/finanzierungen/tilgungsplan");
    const table = await screen.findByRole("table", { name: "Szenarien" });
    expect(within(table).getAllByRole("columnheader", { name: /Praktisch gleich/ })).toHaveLength(
      2,
    );
    expect(
      screen.getByText(/„Einmal tilgen“ und „Finanzieren“ sind praktisch gleichauf/),
    ).toBeInTheDocument();
    expect(screen.queryByText("Höchstes Vermögen")).not.toBeInTheDocument();
  });

  it("shows every month until the financing ends, for all or for one scenario", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/finanzierungen/tilgungsplan");
    const all = await screen.findByRole("table", { name: "Monat für Monat" });
    expect(within(all).getAllByRole("columnheader")).toHaveLength(4);
    const rows = within(all).getAllByRole("row");
    expect(rows).toHaveLength(3); // head, today, January; not the months of the new loan
    expect(rows[1]).toHaveTextContent(/^Heute14\.000,00/);
    expect(rows[2]).toHaveTextContent(/^Januar 20989\.900,00/);

    await user.selectOptions(screen.getByLabelText("Anzeigen"), "Ansparen");
    const one = screen.getByRole("table", { name: "Monat für Monat" });
    // the empty depot is left out, debts are not part of it
    expect(
      within(one)
        .getAllByRole("columnheader")
        .map((h) => h.textContent),
    ).toEqual(["Monat", "Vermögen", "Girokonto", "Tagesgeld"]);
    expect(within(one).getAllByRole("row")[1]).toHaveTextContent(/^Heute14\.000,00/);
  });

  it("shows one plan, each financing once with its share, and edits and deletes it", async () => {
    const user = userEvent.setup();
    const api = fakeApi(planned);
    renderAt("/finanzierungen");
    const plan = await screen.findByRole("region", { name: "Mein Tilgungsplan" });
    expect(plan).toHaveTextContent("Gilt für alle deine Finanzierungen.");
    expect(plan).toHaveTextContent(/Kredit: Einmal tilgen · 2\.000,00.€ am 10\.02\.2097/);
    expect(within(plan).getAllByRole("link")).toHaveLength(1);
    expect(screen.queryByText("Tilgungsplan erstellen")).not.toBeInTheDocument();
    const table = screen.getByRole("table", { name: "Laufende Finanzierungen" });
    expect(await within(table).findByText(/^Einmal tilgen/)).toBeInTheDocument();
    expect(
      within(table).getByText(/^Ansparen · ab März 2097: 400,00.€ im Monat$/),
    ).toBeInTheDocument();
    await user.click(within(plan).getByRole("link", { name: "Tilgungsplan öffnen" }));

    expect(await screen.findByLabelText("Einmal tilgen", { selector: "input" })).toHaveValue(
      "2.000,00",
    );
    expect(await screen.findByText("Aktiv, gilt überall")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Plan löschen" }));
    await user.click(screen.getByRole("button", { name: "Plan wirklich löschen?" }));
    expect(await screen.findByText("Plan gelöscht.")).toBeInTheDocument();
    expect(requestsTo(api, "DELETE", "/repayment-plans/5")).toHaveLength(1);
  });

  it("lets me try something out without changing the plan in force", async () => {
    const user = userEvent.setup();
    const api = fakeApi(planned);
    renderAt("/finanzierungen/tilgungsplan");
    await screen.findByText("Aktiv, gilt überall");
    expect(screen.queryByText(/Du probierst gerade etwas aus/)).not.toBeInTheDocument();

    await user.selectOptions(screen.getByLabelText("Geld für Einmal"), "Aus vorhandenem Geld");
    expect(screen.getByText("Bitte ein Konto wählen.")).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText("Bezahlt von"), "Musterdepot");
    expect(await screen.findByText(/Du probierst gerade etwas aus/)).toBeInTheDocument();
    const once = await screen.findByRole("article", { name: "Einmal tilgen" });
    const apply = within(once).getByRole("button", { name: "Änderungen übernehmen" });
    await waitFor(() => expect(apply).toBeEnabled());
    const requests = requestsTo(api, "POST", "/repayment-plans/5/comparison");
    expect(((await requests.at(-1)!.json()) as { fundings: unknown }).fundings).toEqual([
      { financingId: 6, kind: "existing", accountId: 7 },
    ]);
    await new Promise((resolve) => setTimeout(resolve, 1000)); // longer than the assumptions' delay
    expect(requestsTo(api, "PUT", "/repayment-settings")).toHaveLength(0);
    expect(requestsTo(api, "PUT", "/repayment-plans/5")).toHaveLength(0);
  });

  it("asks for what it can't know, then remembers it", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "GET /repayment-settings": () =>
        Response.json({
          suggestion: {
            mainAccountId: 1,
            monthlyAmount: 50000,
            reserveAccountId: 2,
            depotAccountId: 7,
          },
          fundings: [],
        }),
    });
    renderAt("/finanzierungen/tilgungsplan");
    expect(await screen.findByText(/Bitte die markierten Felder/)).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/repayment-plans/5/comparison")).toHaveLength(0);
    await user.type(screen.getByLabelText("Pauschale pro Monat"), "470");
    await user.type(screen.getByLabelText("Ziel Notgroschen"), "3.000");
    expect(await screen.findByRole("table", { name: "Szenarien" })).toBeInTheDocument();
    await waitFor(() => expect(requestsTo(api, "PUT", "/repayment-settings")).toHaveLength(1), {
      timeout: 2000,
    });
  });

  it("shows the server's rule violation", async () => {
    fakeApi({
      ...base,
      "POST /repayment-plans/5/comparison": () =>
        problem(422, "FINANCING_INVALID", "Schon abbezahlt."),
    });
    renderAt("/finanzierungen/tilgungsplan");
    expect(await screen.findByText("Schon abbezahlt.")).toBeInTheDocument();
  });
});

describe("transfers of a month", () => {
  const routes = {
    ...planned,
    "GET /accounts": () =>
      Response.json([
        ...ACCOUNTS.filter((a) => a.id !== 3 && a.id !== 4).map((a) => ({
          ...a,
          annualCostsReserve: false,
        })),
        { ...DEPOT, id: 3, name: "Taschengeld", kind: "checking" },
        { ...DEPOT, id: 4, name: "Jahreskosten", kind: "savings", annualCostsReserve: true },
        DEPOT,
      ]),
    "POST /repayment-plans/5/comparison": () => Response.json(WITH_MONTHS),
  };

  it("steps through the months on the plan page", async () => {
    const user = userEvent.setup();
    fakeApi(routes);
    renderAt("/finanzierungen/tilgungsplan");
    const table = await screen.findByRole("table", { name: "Überweisungen im Monat" });
    expect(screen.getByText("Februar 2097")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Vorheriger Monat" })).toBeDisabled();
    const row = (text: string) => within(table).getByText(text).closest("tr")!;
    expect(row("Notgroschen")).toHaveTextContent(
      /400,00.€vorher 500,00.€2\.900,00.€ von 3\.000,00.€$/,
    );
    expect(row("Taschengeld")).toHaveTextContent(/300,00.€neu–$/); // spent, so no balance
    expect(row("Zusammen")).toHaveTextContent(/900,00.€Übrig bleiben 53,30.€$/);
    expect(screen.getByText(/Nächste Änderung: März 2097/)).toHaveTextContent(
      /Notgroschen voll: März 2097/,
    );

    await user.click(screen.getByRole("button", { name: "Nächster Monat" }));
    expect(row("Notgroschen")).toHaveTextContent(/0,00.€vorher 400,00.€/); // stop the order
    expect(row("Einmal")).toHaveTextContent(/400,00.€neu400,00.€ von 2\.000,00.€$/);
    expect(screen.getByRole("list", { name: "Einmalige Überweisungen" })).toHaveTextContent(
      /1\.190,00.€ von Jahreskosten auf Girokonto/,
    );
  });

  it("shows the saved plan in the month view of the account that pays", async () => {
    fakeApi({
      ...routes,
      "GET /standing-orders/overview": () =>
        Response.json({
          accountId: 1,
          year: 2097,
          month: 2,
          income: { total: 0, items: [] },
          costs: { total: 0, items: [] },
          transfers: { total: 0, items: [] },
          left: 0,
          errors: [],
          recommendations: [],
          plannedChanges: [],
        }),
    });
    renderAt("/dauerauftraege?ansicht=monat&konto=1&monat=2097-02");
    expect(await screen.findByText("Das überweist du im Februar 2097")).toBeInTheDocument();
    expect(screen.getByRole("table", { name: "Überweisungen im Monat" })).toHaveTextContent(
      "Jahreskosten",
    );
  });
});

describe("the plan per financing", () => {
  const active: ActiveRepaymentPlan = {
    plan: PLAN,
    settings: SETTINGS,
    fundings: [],
    scenario: WITH_MONTHS.scenarios[2]!,
    transfersToday: [],
    accountIds: [1, 2, 7],
  };
  const name = (id: number) => (id === 7 ? "Musterdepot" : "Tagesgeld");
  const withOneOff = (patch: Partial<RepaymentScenario["oneOffs"][number]>) => ({
    ...active,
    scenario: {
      ...active.scenario,
      oneOffs: active.scenario.oneOffs.map((o) => ({ ...o, ...patch })),
    },
  });

  it("says how a one-off payment comes together", () => {
    expect(payoffGoal(active, ONE_OFF, name)).toMatchObject({
      steps: [{ from: "2097-03-01", to: "2097-03-01", amount: 40000 }],
      account: "Tagesgeld",
      result: { ok: true, text: "Bis dahin ist alles zusammen." },
    });
    expect(payoffGoal(withOneOff({ saved: 150000 }), ONE_OFF, name)!.result).toMatchObject({
      ok: false,
      text: expect.stringMatching(/nur 1\.500,00.€ zusammen, es fehlen 500,00/) as string,
    });
    const existing = withOneOff({ funding: "existing", fundingAccountId: 7 });
    expect(payoffGoal(existing, ONE_OFF, name)!.result.text).toBe(
      "Wird ganz von Musterdepot bezahlt, dafür legst du nichts zurück.",
    );
    expect(planLine(existing, ONE_OFF, name)).toBe("Wird von Musterdepot bezahlt");
  });

  it("says nothing about a financing that just keeps running", () => {
    const other = { ...LOAN, id: 8, balloon: undefined };
    expect(payoffGoal(active, other, name)).toBeUndefined();
    expect(planLine(active, other, name)).toBe("Läuft mit der normalen Rate weiter");
  });

  it("names where extra payments come from and whether the balloon payment is covered", () => {
    const goal = payoffGoal(active, LOAN, name)!;
    expect(goal.payments[0]).toMatch(/2\.000,00.€ am 10\.02\.2097: 2\.020,00.€ von Musterdepot/);
    expect(goal.result.ok).toBe(true);
    const short = { ...active, scenario: { ...active.scenario, newLoan: 5000 } };
    expect(payoffGoal(short, LOAN, name)!.result).toMatchObject({ ok: false });
  });

  it("starts a new step after a break or another amount", () => {
    const month = (n: number, amount: number) => ({
      month: `2097-0${n}-01`,
      pots: [{ purpose: "one_off" as const, financingId: 6, accountId: 2, amount, balance: 0 }],
      left: 0,
      annualCosts: 0,
    });
    const months = [month(1, 5), month(2, 5), month(3, 0), month(4, 5), month(5, 7)];
    expect(savingSteps({ ...active.scenario, months }, 6)).toEqual([
      { from: "2097-01-01", to: "2097-02-01", amount: 5 },
      { from: "2097-04-01", to: "2097-04-01", amount: 5 },
      { from: "2097-05-01", to: "2097-05-01", amount: 7 },
    ]);
  });
});

describe("repayment plan model", () => {
  it("takes what the annual-costs account pays off the costs", () => {
    const row = {
      title: "x",
      from: "2097-07-01",
      to: "2097-07-31",
      amounts: {},
      transfers: [
        { purpose: "other" as const, accountId: 4, amount: 5000 },
        { purpose: "first" as const, accountId: 4, amount: 300 },
        { purpose: "other" as const, accountId: 7, amount: 20 },
      ],
    };
    const [budget] = budgets([row], ORDERS, [LOAN, ONE_OFF], SETTINGS, new Set([4]));
    expect(budget!.savings).toBe(5320);
    expect(budget!.costs.at(-1)!.amount).toBe(-5000); // of the 10.000 for the insurance
    expect(budget!.installments.map((i) => i.name)).toEqual(["Kredit"]);
  });

  it("parses what it shows", () => {
    const form = settingsForm({ settings: SETTINGS, suggestion: {}, fundings: [] });
    expect(parseSettings(form).value).toEqual(SETTINGS);
    expect(parseSettings({ ...form, savingsShare: "501" }).errors).toEqual({
      savingsShare: "Höchstens der monatliche Betrag.",
    });
    const automatic = parseSettings({ ...form, monthlyAmount: "", buffer: "50" }).value!;
    expect(automatic.monthlyAmount).toBeUndefined();
    expect(automatic.buffer).toBe(5000);
    expect(parseSettings({ ...form, firstAccountId: "4" }).errors).toEqual({
      firstMonth: "Bitte einen Monat wählen.",
    });
  });

  it("needs a date and an account only with an amount", () => {
    const form = {
      sourceAccountId: "",
      onceAmount: "",
      onceDate: "",
      yearlyAmount: "",
      savingsMonthly: "",
    };
    expect(parseChoice(form).value).toEqual({ onceAmount: 0, yearlyAmount: 0 });
    expect(Object.keys(parseChoice({ ...form, yearlyAmount: "5" }).errors)).toEqual([
      "onceDate",
      "sourceAccountId",
    ]);
  });

  it("knows where the financing ends when a new loan runs on", () => {
    const course = ["2096-12-10", "2097-12-31", "2098-01-31", "2098-02-28"].map((date) =>
      point(date, 1, 0),
    );
    const long = [scenario({ course, newLoan: 5 }), scenario({ kind: "save", course })];
    expect(financingEnd(long, "2098-01-15")).toBe(2);
    expect(financingEnd([scenario({ course })], "2098-01-15")).toBeUndefined();
    expect(financingEnd(long, undefined)).toBeUndefined();
  });

  it("describes a plan", () => {
    expect(planText({ ...PLAN, scenario: "save" })).toBe("");
    expect(
      planText({ ...PLAN, scenario: "yearly", choice: { ...PLAN.choice, yearlyAmount: 50000 } }),
    ).toMatch(/^2\.000,00.€ am 10\.02\.2097 · danach 500,00.€ pro Jahr$/);
  });

  it("adds up transfers per purpose and says what is missing", () => {
    const s = scenario({
      kind: "yearly",
      extraPayments: [
        {
          date: "2097-06-01",
          amount: 100000,
          fee: 1000,
          fromSavings: 101000,
          fromSource: 0,
          fromMain: 0,
        },
      ],
      oneOffs: [
        {
          financingId: 6,
          name: "Einmal",
          dueDate: "2098-01-15",
          amount: 200000,
          saved: 150000,
          funding: "save",
          fundingAccountId: 2,
        },
      ],
      phases: [
        {
          from: "2097-01-01",
          to: "2097-12-31",
          transfers: [
            { purpose: "first", accountId: 4, amount: 100 },
            { purpose: "other", accountId: 4, amount: 50 },
            { purpose: "financing", financingId: 5, accountId: 2, amount: 7 },
          ],
        },
      ],
    });
    const name = (id: number) => `Konto ${id}`;
    const plan = savingsPlan(s, [{ accountId: 2, amount: 9 }], SETTINGS, "Kredit", name);
    expect(plan.columns.map((c) => c.label)).toEqual(["Notgroschen", "Kredit", "Konto 4"]);
    expect(plan.rows.map((r) => r.amounts)).toEqual([
      { reserve: 9 },
      { "account-4": 150, financing: 7 },
    ]);
    const goals = savingsGoals(s, SETTINGS, "Kredit", name).map((g) => `${g.label}: ${g.text}`);
    expect(goals[0]).toMatch(/nur 1\.500,00/);
    expect(goals[1]).toMatch(/^Notgroschen: 3\.000,00.€ sind ab Januar 2097 schon da/);
    expect(goals[2]).toMatch(/jedes Jahr 1\.010,00.€ Sondertilgung mit Gebühr und die Schlussrate/);
  });
});
