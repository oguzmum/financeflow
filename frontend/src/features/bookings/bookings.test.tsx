import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it } from "vitest";
import { vi } from "vitest";
import { App } from "../../App";
import type { BookingInput } from "../../api/types";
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

const masterData = {
  "GET /system/info": () => systemInfo(),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
};

/** Async: the button appears once the system info says capture is on (WP-53). */
const fab = () =>
  within(screen.getByRole("navigation", { name: "Hauptnavigation mobil" })).findByRole("button", {
    name: "Buchung erfassen",
  });

afterEach(() => {
  vi.unstubAllGlobals();
  window.localStorage.clear();
});

describe("capture", () => {
  it("saves an expense via a most-used chip and confirms it", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...masterData,
      "GET /bookings": () => Response.json({ items: [booking({ id: 1 }), booking({ id: 2 })] }),
      "POST /bookings": async (request) => {
        const input = (await request.clone().json()) as BookingInput;
        return Response.json(booking({ id: 99, amount: input.amount }), { status: 201 });
      },
    });
    renderAt("/");
    await user.click(await fab());
    const sheet = await screen.findByRole("dialog", { name: "Buchung erfassen" });

    await user.type(within(sheet).getByLabelText("Betrag"), "42,90");
    await user.click(await within(sheet).findByRole("button", { name: /Supermarkt/ }));
    await user.type(within(sheet).getByLabelText("Notiz"), "Wocheneinkauf");
    await user.click(within(sheet).getByRole("button", { name: "Ausgabe speichern" }));

    expect(await screen.findByText(/Ausgabe gespeichert: −42,90/)).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/bookings");
    expect(await post!.json()).toMatchObject({
      kind: "expense",
      amount: 4290,
      accountId: 1,
      categoryId: 11,
      note: "Wocheneinkauf",
    });
    expect(post!.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(window.localStorage.getItem("ff.capture.lastAccountId")).toBe("1");
  });

  it("retries with the same Idempotency-Key after a lost connection", async () => {
    const user = userEvent.setup();
    let attempts = 0;
    const api = fakeApi({
      ...masterData,
      "GET /bookings": () => Response.json({ items: [] }),
      "POST /bookings": () => {
        attempts += 1;
        if (attempts === 1) throw new TypeError("Failed to fetch");
        return Response.json(booking({ id: 99 }), { status: 201 });
      },
    });
    renderAt("/");
    await user.click(await fab());
    const sheet = await screen.findByRole("dialog", { name: "Buchung erfassen" });
    await user.type(within(sheet).getByLabelText("Betrag"), "42,90");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "11");

    await user.click(within(sheet).getByRole("button", { name: "Ausgabe speichern" }));
    expect(await within(sheet).findByRole("alert")).toHaveTextContent(/keine doppelte Buchung/);
    await user.click(within(sheet).getByRole("button", { name: "Ausgabe speichern" }));

    expect(await screen.findByText(/Ausgabe gespeichert/)).toBeInTheDocument();
    const keys = requestsTo(api, "POST", "/bookings").map((r) => r.headers.get("Idempotency-Key"));
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
  });

  it("explains a transfer without a target account and sends nothing", async () => {
    const user = userEvent.setup();
    const api = fakeApi({ ...masterData, "GET /bookings": () => Response.json({ items: [] }) });
    renderAt("/");
    await user.click(await fab());
    const sheet = await screen.findByRole("dialog", { name: "Buchung erfassen" });
    await user.click(within(sheet).getByRole("button", { name: "Umbuchung" }));
    await user.type(within(sheet).getByLabelText("Betrag"), "200");
    await user.click(within(sheet).getByRole("button", { name: "Umbuchung speichern" }));

    expect(within(sheet).getByLabelText("Nach")).toBeInvalid();
    expect(within(sheet).getByText("Zielkonto fehlt. Bitte ein Konto wählen.")).toBeInTheDocument();
    expect(
      within(sheet).getByText("Nicht gespeichert. Bitte die markierten Felder prüfen."),
    ).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/bookings")).toHaveLength(0);
  });

  it("shows the server's rule message", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...masterData,
      "GET /bookings": () => Response.json({ items: [] }),
      "POST /bookings": () =>
        problem(422, "BOOKING_AFTER_ACCOUNT_CLOSED", "Das Konto ist geschlossen."),
    });
    renderAt("/");
    await user.click(await fab());
    const sheet = await screen.findByRole("dialog", { name: "Buchung erfassen" });
    await user.type(within(sheet).getByLabelText("Betrag"), "5");
    await user.selectOptions(within(sheet).getByLabelText("Kategorie"), "20");
    await user.click(within(sheet).getByRole("button", { name: "Ausgabe speichern" }));
    expect(await within(sheet).findByRole("alert")).toHaveTextContent("Das Konto ist geschlossen.");
  });
});

describe("booking list", () => {
  const listed = [
    booking({ id: 1, note: "Wocheneinkauf" }),
    booking({
      id: 2,
      kind: "transfer",
      amount: 20000,
      category: undefined,
      toAccount: { id: 2, name: "Tagesgeld" },
    }),
    booking({
      id: 3,
      date: "2026-11-13",
      kind: "income",
      amount: 4590,
      category: { id: 40, main: "Gehalt" },
    }),
  ];

  it("shows day groups and loads the next page by cursor", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...masterData,
      "GET /bookings": (_request, url) =>
        url.searchParams.get("cursor") === "c2"
          ? Response.json({ items: [booking({ id: 4, date: "2026-10-01" })] })
          : Response.json({ items: listed, nextCursor: "c2" }),
    });
    renderAt("/buchungen");

    const list = await screen.findByRole("list");
    expect(within(list).getByText("So, 15.11.2026")).toBeInTheDocument();
    expect(within(list).getByText("Fr, 13.11.2026")).toBeInTheDocument();
    expect(within(list).getByText("Girokonto → Tagesgeld")).toBeInTheDocument();
    expect(within(list).getByText(/^\+45,90/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Weitere laden" }));
    expect(await within(list).findByText("Do, 01.10.2026")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Keine weiteren Buchungen" })).toBeDisabled();
    expect(requestsTo(api, "GET", "/bookings").at(-1)?.url).toContain("cursor=c2");
  });

  it("sends search and filters to the API", async () => {
    const user = userEvent.setup();
    const api = fakeApi({ ...masterData, "GET /bookings": () => Response.json({ items: listed }) });
    renderAt("/buchungen");
    await screen.findByRole("list");

    await user.type(screen.getByLabelText("Suche"), "einkauf");
    await user.selectOptions(screen.getByLabelText("Konto"), "3");
    await user.selectOptions(screen.getByLabelText("Kategorie"), "10");

    await waitFor(() => {
      const url = new URL(requestsTo(api, "GET", "/bookings").at(-1)!.url);
      expect(url.searchParams.get("q")).toBe("einkauf");
      expect(url.searchParams.get("accountId")).toBe("3");
      expect(url.searchParams.get("categoryId")).toBe("10");
    });
  });

  it("edits a booking", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...masterData,
      "GET /bookings": () => Response.json({ items: listed }),
      "PUT /bookings/1": async (request) =>
        Response.json({ ...listed[0], ...(await request.clone().json()) }),
    });
    renderAt("/buchungen");
    await user.click(
      within(await screen.findByRole("list")).getByRole("button", {
        name: /Lebensmittel › Supermarkt/,
      }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Buchung bearbeiten" });

    const amount = within(sheet).getByLabelText("Betrag");
    expect(amount).toHaveValue("42,90");
    await user.clear(amount);
    await user.type(amount, "43,10");
    await user.click(within(sheet).getByRole("button", { name: "Speichern" }));

    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
    const [put] = requestsTo(api, "PUT", "/bookings/1");
    expect(await put!.json()).toEqual({
      kind: "expense",
      date: "2026-11-15",
      amount: 4310,
      accountId: 1,
      categoryId: 11,
      note: "Wocheneinkauf",
    });
  });

  it("deletes only after a second, confirming click", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...masterData,
      "GET /bookings": () => Response.json({ items: listed }),
      "DELETE /bookings/1": () => new Response(null, { status: 204 }),
    });
    renderAt("/buchungen");
    await user.click(
      within(await screen.findByRole("list")).getByRole("button", {
        name: /Lebensmittel › Supermarkt/,
      }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Buchung bearbeiten" });

    await user.click(within(sheet).getByRole("button", { name: "Löschen" }));
    expect(requestsTo(api, "DELETE", "/bookings/1")).toHaveLength(0);
    await user.click(within(sheet).getByRole("button", { name: "Wirklich löschen?" }));

    await waitFor(() => expect(requestsTo(api, "DELETE", "/bookings/1")).toHaveLength(1));
    await waitFor(() => expect(screen.queryByRole("dialog")).not.toBeInTheDocument());
  });

  it("offers capture when there are no bookings yet", async () => {
    fakeApi({ ...masterData, "GET /bookings": () => Response.json({ items: [] }) });
    renderAt("/buchungen");
    expect(await screen.findByText("Noch keine Buchungen.")).toBeInTheDocument();
  });
});

describe("booking list with capture off (WP-53)", () => {
  const off = { ...masterData, "GET /system/info": () => systemInfo(false) };

  it("lists bookings read-only: no edit buttons, no editor", async () => {
    const user = userEvent.setup();
    fakeApi({ ...off, "GET /bookings": () => Response.json({ items: [booking({ id: 1 })] }) });
    renderAt("/buchungen");
    const list = await screen.findByRole("list");
    expect(within(list).getByText("Lebensmittel › Supermarkt")).toBeInTheDocument();
    expect(within(list).queryByRole("button")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /bearbeiten/ })).not.toBeInTheDocument();
    await user.click(within(list).getByText("Lebensmittel › Supermarkt"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("points to the import instead of capture when there are no bookings", async () => {
    fakeApi({ ...off, "GET /bookings": () => Response.json({ items: [] }) });
    renderAt("/buchungen");
    expect(await screen.findByText(/kommen aus Money Manager/)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Zum Import" })).toHaveAttribute("href", "/import");
    expect(screen.queryByRole("button", { name: "Buchung erfassen" })).not.toBeInTheDocument();
  });
});
