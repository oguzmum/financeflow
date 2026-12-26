import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { describe, expect, it } from "vitest";
import { App } from "../../App";
import type { Financing, RepaymentComparison } from "../../api/types";
import { ACCOUNTS, TREES, fakeApi, problem, requestsTo, systemInfo } from "../../test/fakeApi";
import { initialRepaymentForm, validateRepaymentForm } from "./repayment";

/** Fictional loan. */
const LOAN: Financing = {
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
  bookFrom: "2025-01-15",
  nextPayment: {
    dueDate: "2097-01-15",
    kind: "installment",
    payment: 25000,
    interest: 1000,
    principal: 24000,
    remaining: 800000,
    status: "planned",
    assumed: false,
    last: false,
    balloon: false,
  },
  terms: [{ validFrom: "2025-01-15", interestRate: 4, installment: 25000, assumed: false }],
  extraPayments: [],
  balanceChecks: [],
};

const RESULT: RepaymentComparison = {
  horizon: "2098-01-15",
  variants: [
    { kind: "keep", endValue: 310000, differenceToKeep: 0, available: 303000 },
    { kind: "savings", endValue: 306000, differenceToKeep: -4000, available: 303000 },
    { kind: "repay", endValue: 312000, differenceToKeep: 2000, available: 0 },
  ],
  best: "repay",
  repayment: {
    amount: 300000,
    fee: 3000,
    leftover: 0,
    interestSaved: 12000,
    lastPaymentBefore: 600000,
    lastPaymentAfter: 288000,
    payoffDate: "2098-01-15",
  },
  breakEvenPermille: 57,
};

const base = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
  "GET /financings/5": () => Response.json(LOAN),
  "GET /financings/5/schedule": () => Response.json([LOAN.nextPayment]),
  "POST /financings/5/repayment-comparison": () => Response.json(RESULT),
  "POST /financings/5/extra-payments": () => Response.json(LOAN),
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

describe("repayment comparison", () => {
  it("is reached from the financing, compares and plans the extra payment", async () => {
    const user = userEvent.setup();
    const api = fakeApi(base);
    renderAt("/finanzierungen/5");
    await user.click(await screen.findByRole("link", { name: "Lohnt sich das?" }));
    expect(
      await screen.findByRole("heading", { name: "Sondertilgung prüfen" }),
    ).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/financings/5/repayment-comparison")).toHaveLength(0);

    await user.type(screen.getByLabelText("Betrag"), "3.030");
    const table = await screen.findByRole("table", { name: "Vergleich" });
    expect(
      await requestsTo(api, "POST", "/financings/5/repayment-comparison").at(-1)!.json(),
    ).toEqual({
      amount: 303000,
      date: "2097-01-15",
      saleTax: 0,
      feePermille: 10,
      returnPermille: 50,
      savingsPermille: 20,
      gainsTaxPermille: 185,
    });
    const best = within(table).getByText("rechnerisch vorn").closest("tr")!;
    expect(best).toHaveTextContent("Tilgen");
    expect(best).toHaveTextContent("3.120,00");
    expect(screen.getByText("5,7 %")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Als Sondertilgung einplanen" }));
    expect(await screen.findByText(/Sondertilgung am 15.01.2097 eingeplant/)).toBeInTheDocument();
    expect(await requestsTo(api, "POST", "/financings/5/extra-payments")[0]!.json()).toEqual({
      dueDate: "2097-01-15",
      amount: 300000,
    });
  });

  it("shows field errors and the server's rule violation", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "POST /financings/5/repayment-comparison": () =>
        problem(422, "FINANCING_INVALID", "Schon abbezahlt."),
    });
    renderAt("/finanzierungen/5/sondertilgung");
    await user.type(await screen.findByLabelText("Betrag"), "100");
    expect(await screen.findByText("Schon abbezahlt.")).toBeInTheDocument();
    await user.clear(screen.getByLabelText("Gebühr der Bank"));
    await user.type(screen.getByLabelText("Gebühr der Bank"), "50");
    expect(screen.getByText("0 bis 10 %, eine Nachkommastelle.")).toBeInTheDocument();
    expect(screen.queryByText("Schon abbezahlt.")).not.toBeInTheDocument();
  });
});

describe("validateRepaymentForm", () => {
  it("refuses a tax as high as the amount and a date that isn't in the future", () => {
    const form = { ...initialRepaymentForm("2027-01-01"), amount: "100", saleTax: "100" };
    expect(validateRepaymentForm(form, "2027-01-01").errors).toEqual({
      saleTax: "Die Steuer muss kleiner als der Betrag sein.",
      date: "Bitte ein Datum nach heute wählen.",
    });
  });
});
