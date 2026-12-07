import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { Account } from "../../api/types";
import { ACCOUNTS, TREES, fakeApi, problem, requestsTo, systemInfo } from "../../test/fakeApi";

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

const base = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
};

const main = () => screen.getByRole("main");

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("accounts page", () => {
  it("shows open accounts per scope with sub-accounts, and closed ones apart", async () => {
    fakeApi(base);
    renderAt("/konten");

    expect(await screen.findByRole("heading", { name: "Privat" })).toBeInTheDocument();
    expect(screen.getByText("3 offen, 1 geschlossen")).toBeInTheDocument();
    const giro = screen.getByRole("heading", { name: "Girokonto" }).closest("article")!;
    expect(within(giro).getByText("Gesamtsaldo mit Unterkonten")).toBeInTheDocument();
    expect(within(giro).getByRole("button", { name: /Tagesgeld/ })).toBeInTheDocument();
    expect(within(giro).getByText("Girokonto selbst")).toBeInTheDocument();
    // Scope total: 1.200,00 + 5.000,00 + 50,00
    expect(screen.getByText("6.250,00 €")).toBeInTheDocument();
    expect(screen.getByText("Geschlossene Konten (1)")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Altkonto/ })).toBeInTheDocument();
    // Sub-accounts get no own card
    expect(screen.queryByRole("heading", { name: "Tagesgeld" })).not.toBeInTheDocument();
  });

  it("creates a top-level account", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /accounts": async (request) => {
        const body = (await request.clone().json()) as Account;
        return Response.json({ ...body, id: 9, balance: 0 }, { status: 201 });
      },
    });
    renderAt("/konten");
    await user.click(await within(main()).findByRole("button", { name: "Konto anlegen" }));
    const sheet = await screen.findByRole("dialog", { name: "Konto anlegen" });

    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(within(sheet).getByText("Bitte einen Namen eingeben.")).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/accounts")).toHaveLength(0);

    await user.type(within(sheet).getByLabelText("Name"), "  Geschäftskasse ");
    await user.selectOptions(within(sheet).getByLabelText("Kontoart"), "cash");
    await user.click(within(sheet).getByRole("button", { name: "Geschäftlich" }));
    await user.click(within(sheet).getByLabelText("Konto für jährliche Kosten"));
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    expect(
      await screen.findByText("Konto „Geschäftskasse“ angelegt.", {
        exact: false,
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/accounts");
    expect(await post!.json()).toEqual({
      name: "Geschäftskasse",
      kind: "cash",
      scope: "business",
      annualCostsReserve: true,
    });
  });

  it("creates a sub-account in the parent's scope", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /accounts": () =>
        Response.json(
          { id: 9, name: "Urlaub", kind: "savings", scope: "private", parentId: 1, balance: 0 },
          { status: 201 },
        ),
    });
    renderAt("/konten");
    await user.click(
      await screen.findByRole("button", { name: "Unterkonto für Girokonto anlegen" }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Unterkonto anlegen" });

    expect(within(sheet).getByText("Unterkonto von „Girokonto“")).toBeInTheDocument();
    expect(within(sheet).queryByRole("group", { name: "Bereich" })).not.toBeInTheDocument();
    await user.type(within(sheet).getByLabelText("Name"), "Urlaub");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    await screen.findByText(/angelegt/, { selector: ".app-status" });
    const [post] = requestsTo(api, "POST", "/accounts");
    expect(await post!.json()).toEqual({
      name: "Urlaub",
      kind: "savings",
      scope: "private",
      parentId: 1,
    });
  });

  it("previews and books a balance correction", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "GET /accounts": (_, url) =>
        Response.json(
          url.searchParams.has("asOf")
            ? ACCOUNTS.map((a) => (a.id === 3 ? { ...a, balance: 8450 } : a))
            : ACCOUNTS,
        ),
      "POST /accounts/3/balance-corrections": () =>
        Response.json({
          booking: {
            id: 77,
            kind: "correction",
            date: "2026-11-17",
            amount: 450,
            direction: "decrease",
            account: { id: 3, name: "Bargeld" },
          },
        }),
    });
    renderAt("/konten");
    await user.click(await screen.findByRole("button", { name: "Saldo von Bargeld korrigieren" }));
    const sheet = await screen.findByRole("dialog", { name: "Bargeld" });

    expect(await within(sheet).findByText("84,50 €")).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText("Tatsächlicher Saldo"), "80");
    expect(within(sheet).getByText("−4,50 €")).toBeInTheDocument();
    await user.type(within(sheet).getByLabelText("Notiz"), "Kasse gezählt");
    await user.click(within(sheet).getByRole("button", { name: "Korrektur buchen" }));

    expect(
      await screen.findByText("Saldokorrektur gebucht: −4,50 €", {
        exact: false,
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/accounts/3/balance-corrections");
    expect(await post!.clone().json()).toMatchObject({ realBalance: 8000, note: "Kasse gezählt" });
    expect(post!.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("says when a matching balance books nothing", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "POST /accounts/3/balance-corrections": () => Response.json({}),
    });
    renderAt("/konten");
    await user.click(await screen.findByRole("button", { name: "Saldo von Bargeld korrigieren" }));
    const sheet = await screen.findByRole("dialog", { name: "Bargeld" });
    await within(sheet).findByText("50,00 €");
    await user.type(within(sheet).getByLabelText("Tatsächlicher Saldo"), "50");
    expect(within(sheet).getByText("Stimmt schon, es wird nichts gebucht.")).toBeInTheDocument();
    await user.click(within(sheet).getByRole("button", { name: "Korrektur buchen" }));

    expect(
      await screen.findByText("nichts gebucht", { exact: false, selector: ".app-status" }),
    ).toBeInTheDocument();
  });

  it("closes only after a second click and shows the server's refusal", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PUT /accounts/3/closure": () =>
        problem(
          422,
          "ACCOUNT_BALANCE_NOT_ZERO",
          "Das Konto „Bargeld“ steht bei 50,00 €. Schließen geht nur bei 0,00 €.",
        ),
    });
    renderAt("/konten");
    await user.click(await screen.findByRole("button", { name: "Bargeld schließen" }));
    const sheet = await screen.findByRole("dialog", { name: "Bargeld" });

    await user.click(within(sheet).getByRole("button", { name: "Konto schließen" }));
    expect(requestsTo(api, "PUT", "/accounts/3/closure")).toHaveLength(0);
    await user.click(within(sheet).getByRole("button", { name: "Wirklich schließen?" }));

    expect(await within(sheet).findByRole("alert")).toHaveTextContent(
      "Schließen geht nur bei 0,00 €",
    );
    expect(within(sheet).getByRole("button", { name: "Konto schließen" })).toBeInTheDocument();
  });

  it("offers only editing for a closed account and explains a refused delete", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "DELETE /accounts/4": () =>
        problem(
          409,
          "ACCOUNT_IN_USE",
          "Das Konto „Altkonto“ hat Buchungen und lässt sich nicht löschen.",
        ),
    });
    renderAt("/konten");
    await user.click(await screen.findByRole("button", { name: /Altkonto/ }));
    const sheet = await screen.findByRole("dialog", { name: "Altkonto" });

    expect(within(sheet).queryByRole("group", { name: "Aktion" })).not.toBeInTheDocument();
    expect(within(sheet).getByText(/geschlossen am 31\.01\.2024/)).toBeInTheDocument();
    await user.click(within(sheet).getByRole("button", { name: "Löschen" }));
    await user.click(within(sheet).getByRole("button", { name: "Wirklich löschen?" }));
    expect(await within(sheet).findByRole("alert")).toHaveTextContent("hat Buchungen");
  });

  it("renames a sub-account without sending a scope", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PATCH /accounts/2": async (request) =>
        Response.json({ ...ACCOUNTS[1], ...((await request.clone().json()) as object) }),
    });
    renderAt("/konten");
    await user.click(await screen.findByRole("button", { name: /Tagesgeld/ }));
    const sheet = await screen.findByRole("dialog", { name: "Tagesgeld" });

    // the annual-costs mark is shown and kept (WP-55)
    expect(within(sheet).getByLabelText("Konto für jährliche Kosten")).toBeChecked();
    const name = within(sheet).getByLabelText("Name");
    await user.clear(name);
    await user.type(name, "Notgroschen");
    await user.click(within(sheet).getByRole("button", { name: "Speichern" }));

    expect(
      await screen.findByText("„Notgroschen“ gespeichert.", {
        exact: false,
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const [patch] = requestsTo(api, "PATCH", "/accounts/2");
    expect(await patch!.json()).toEqual({
      name: "Notgroschen",
      kind: "savings",
      annualCostsReserve: true,
    });
  });
});

describe("accounts page with capture off (WP-53)", () => {
  it("offers no balance correction", async () => {
    const user = userEvent.setup();
    fakeApi({ ...base, "GET /system/info": () => systemInfo(false) });
    renderAt("/konten");
    const giro = (await screen.findByRole("heading", { name: "Girokonto" })).closest("article")!;
    expect(
      within(giro).queryByRole("button", { name: /Saldo von .* korrigieren/ }),
    ).not.toBeInTheDocument();
    await user.click(within(giro).getByRole("button", { name: "Girokonto bearbeiten" }));
    const tabs = await screen.findByRole("group", { name: "Aktion" });
    expect(within(tabs).getByRole("button", { name: "Schließen" })).toBeInTheDocument();
    expect(
      within(tabs).queryByRole("button", { name: "Saldo korrigieren" }),
    ).not.toBeInTheDocument();
  });
});
