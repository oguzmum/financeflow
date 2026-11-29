import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, useLocation } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { fakeApi, problem, requestsTo } from "../../test/fakeApi";
import { COLUMNS_KEY } from "./CarCostsPage";
import { CARS, FIELDS, SETTINGS, car, details, keyFigures } from "./fixtures";
import type { Car, CarInput } from "./model";

function LocationProbe() {
  const current = useLocation();
  return <output data-testid="location">{`${current.pathname}${current.search}`}</output>;
}
const location = () => screen.getByTestId("location").textContent ?? "";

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

function carApi(cars: Car[] = CARS, extra: Parameters<typeof fakeApi>[0] = {}) {
  return fakeApi({
    "GET /car-costs/settings": () => Response.json(SETTINGS),
    "GET /car-costs/fields": () => Response.json({ fields: FIELDS }),
    "GET /car-costs/candidates": (_, url) =>
      Response.json(url.searchParams.get("archived") === "true" ? [] : cars),
    "POST /car-costs/preview": () =>
      Response.json({
        keyFigures: keyFigures({ fullCostPerMonth: 51234, fromAccountPerMonth: 45678 }),
        details: details({ computedInstallment: 45289, installment: 45289 }),
      }),
    ...extra,
  });
}

const table = () => screen.getByRole("table", { name: "Autos" });
const rowNames = () =>
  within(table())
    .getAllByRole("row")
    .slice(1)
    .map((row) => within(row).getAllByRole("rowheader")[0]!.textContent);

beforeEach(() => {
  window.localStorage.clear();
});

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("car list (desktop)", () => {
  beforeEach(wide);

  it("lists the cars by full cost with the cheapest marked and sorts by a clicked column", async () => {
    const user = userEvent.setup();
    carApi();
    renderAt("/autokosten");
    expect(await screen.findByRole("heading", { name: "Autokosten" })).toBeInTheDocument();
    await screen.findByRole("table", { name: "Autos" });
    expect(rowNames()[0]).toContain("Volta E3");
    expect(within(table()).getByText("günstigster")).toBeInTheDocument();
    expect(within(table()).getByText("Eigenes Angebot: Leasing")).toBeInTheDocument();
    expect(screen.getByRole("columnheader", { name: /Vollkosten/ })).toHaveAttribute(
      "aria-sort",
      "ascending",
    );

    await user.click(screen.getByRole("button", { name: /^Preis/ }));
    expect(rowNames()[0]).toContain("Brennwerk");
    expect(screen.getByRole("columnheader", { name: /^Preis/ })).toHaveAttribute(
      "aria-sort",
      "ascending",
    );
    expect(location()).toContain("sort=price");
    await user.click(screen.getByRole("button", { name: /^Preis/ }));
    expect(rowNames()[0]).toContain("Hybrida");
    expect(location()).toContain("dir=desc");
    expect(screen.getByText(/Schätzung: Restwert/)).toBeInTheDocument();
  });

  it("filters, shows the count and resets the filters", async () => {
    const user = userEvent.setup();
    carApi();
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    expect(screen.getByText("3 Autos")).toBeInTheDocument();

    await user.selectOptions(screen.getByRole("combobox", { name: "Antrieb" }), "electric");
    expect(screen.getByText("1 von 3 Autos")).toBeInTheDocument();
    expect(location()).toContain("drive=electric");

    await user.type(screen.getByRole("searchbox"), "Süd");
    expect(await screen.findByText("Kein Auto passt zu den Filtern")).toBeInTheDocument();
    await user.click(screen.getAllByRole("button", { name: "Filter zurücksetzen" })[0]!);
    expect(screen.getByText("3 Autos")).toBeInTheDocument();
    expect(location()).toBe("/autokosten");
  });

  it("restores the view from the URL", async () => {
    carApi();
    renderAt("/autokosten?acq=own&cols=price,f1");
    await screen.findByRole("table", { name: "Autos" });
    expect(rowNames()).toEqual(["Hybrida Plus"]);
    const headers = within(table())
      .getAllByRole("columnheader")
      .map((h) => h.textContent?.trim())
      .filter(Boolean);
    expect(headers).toEqual([
      "Zum Vergleich wählen",
      "Fahrzeug",
      "Preis",
      "Anhängelast (kg)",
      "Aktionen",
    ]);
  });

  it("chooses columns, remembers them and shows custom fields", async () => {
    const user = userEvent.setup();
    carApi();
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    await user.click(screen.getByRole("button", { name: "Spalten (11 von 17)" }));
    const sheet = await screen.findByRole("dialog", { name: "Spalten" });
    await user.click(within(sheet).getByRole("checkbox", { name: "Anhängelast (kg)" }));
    await user.click(within(sheet).getByRole("checkbox", { name: "PS" }));
    expect(screen.getByRole("columnheader", { name: /Anhängelast/ })).toBeInTheDocument();
    expect(screen.queryByRole("columnheader", { name: /^PS/ })).not.toBeInTheDocument();
    expect(within(table()).getByText("1.500 kg")).toBeInTheDocument();
    expect(window.localStorage.getItem(COLUMNS_KEY)).toContain("f1");
    expect(window.localStorage.getItem(COLUMNS_KEY)).not.toContain("power");
    expect(location()).toContain("cols=");
  });

  it("picks at most four cars and opens the comparison", async () => {
    const user = userEvent.setup();
    const many = [1, 2, 3, 4, 5].map((id) =>
      car(id, { make: `Marke${id}`, model: "M" }, { fullCostPerMonth: 40000 + id * 1000 }),
    );
    carApi(many);
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    for (const id of [1, 2, 3, 4]) {
      await user.click(screen.getByRole("checkbox", { name: `Marke${id} M vergleichen` }));
    }
    expect(screen.getByRole("checkbox", { name: "Marke5 M vergleichen" })).toBeDisabled();
    expect(screen.getByText(/höchstens 4 Autos/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Vergleichen (4)" }));
    expect(location()).toBe("/autokosten/vergleich?ids=1,2,3,4");
  });

  it("shows the empty state", async () => {
    carApi([]);
    renderAt("/autokosten");
    expect(await screen.findByText("Noch keine Autos")).toBeInTheDocument();
    expect(screen.getAllByRole("button", { name: "Auto hinzufügen" }).length).toBe(2);
  });

  it("archives, duplicates and deletes from the row actions", async () => {
    const user = userEvent.setup();
    const api = carApi(CARS, {
      "PUT /car-costs/candidates/2": async (request) =>
        Response.json(car(2, (await request.clone().json()) as CarInput)),
      "POST /car-costs/candidates/2/duplicate": () => Response.json(car(9)),
      "DELETE /car-costs/candidates/2": () => new Response(null, { status: 204 }),
    });
    vi.spyOn(window, "confirm").mockReturnValue(true);
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });

    await user.click(screen.getByRole("button", { name: "Aktionen für Brennwerk Tourer 1.5" }));
    await user.click(await screen.findByRole("button", { name: "Archivieren" }));
    expect(await screen.findByText("„Brennwerk Tourer 1.5“ archiviert.")).toBeInTheDocument();
    const [put] = requestsTo(api, "PUT", "/car-costs/candidates/2");
    expect(((await put!.json()) as CarInput).archived).toBe(true);

    await user.click(screen.getByRole("button", { name: "Aktionen für Brennwerk Tourer 1.5" }));
    await user.click(await screen.findByRole("button", { name: "Duplizieren" }));
    expect(await screen.findByText("„Brennwerk Tourer 1.5“ dupliziert.")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Aktionen für Brennwerk Tourer 1.5" }));
    await user.click(await screen.findByRole("button", { name: "Löschen" }));
    expect(await screen.findByText("„Brennwerk Tourer 1.5“ gelöscht.")).toBeInTheDocument();
    expect(requestsTo(api, "DELETE", "/car-costs/candidates/2")).toHaveLength(1);
  });
});

describe("car form", () => {
  beforeEach(wide);

  it("shows the standard read-only, the fields of the chosen drive and acquisition, and a live preview", async () => {
    const user = userEvent.setup();
    const api = carApi();
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    await user.click(screen.getByRole("button", { name: "Auto hinzufügen" }));
    const panel = screen.getByRole("complementary", { name: "Auto hinzufügen" });
    const form = within(panel);

    expect(form.getByRole("note")).toHaveTextContent(
      "Standard aus den Vergleichsparametern: Finanzierung 20",
    );
    expect(form.queryByRole("textbox", { name: "Sollzins p. a." })).not.toBeInTheDocument();
    expect(form.getByRole("textbox", { name: "Tank" })).toBeInTheDocument();
    expect(form.queryByRole("textbox", { name: "Akku netto" })).not.toBeInTheDocument();

    await user.click(form.getByRole("button", { name: "Elektro" }));
    expect(form.queryByRole("textbox", { name: "Tank" })).not.toBeInTheDocument();
    expect(form.getByRole("textbox", { name: "Akku netto" })).toBeInTheDocument();
    await user.click(form.getByRole("button", { name: "Plug-in" }));
    expect(form.getByRole("textbox", { name: "Elektrischer Anteil" })).toBeInTheDocument();
    await user.click(form.getByRole("button", { name: "Verbrenner" }));

    await user.click(form.getByRole("button", { name: "Leasing" }));
    expect(form.getByRole("textbox", { name: "Leasingrate" })).toBeInTheDocument();
    expect(form.getByRole("textbox", { name: "Freikilometer" })).toBeInTheDocument();
    await user.click(form.getByRole("button", { name: "Standard" }));
    await user.click(form.getByRole("button", { name: "eigenes Angebot eintragen" }));
    expect(form.getByRole("button", { name: "Finanzierung" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(form.getByRole("textbox", { name: "Sollzins p. a." })).toHaveValue("3,990");
    await user.click(form.getByRole("button", { name: "Standard" }));

    await user.type(form.getByRole("combobox", { name: "Marke" }), "Testmarke");
    await user.type(form.getByRole("textbox", { name: "Modell" }), "Kombi");
    await user.type(form.getByRole("textbox", { name: "Angebotspreis inkl. Extras" }), "30000");
    await user.type(form.getByRole("textbox", { name: "Verbrauch" }), "6,5");
    expect(await form.findByTestId("preview-full")).toHaveTextContent("512,34");
    const preview = requestsTo(api, "POST", "/car-costs/preview");
    expect(((await preview.at(-1)!.json()) as CarInput).fuelConsumption).toBe(6.5);
  });

  it("shows the computed installment of an own financing and takes over the offer's rate", async () => {
    const user = userEvent.setup();
    carApi();
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    await user.click(screen.getByRole("button", { name: "Auto hinzufügen" }));
    const form = within(screen.getByRole("complementary", { name: "Auto hinzufügen" }));
    await user.type(form.getByRole("combobox", { name: "Marke" }), "Testmarke");
    await user.type(form.getByRole("textbox", { name: "Modell" }), "Kombi");
    await user.type(form.getByRole("textbox", { name: "Angebotspreis inkl. Extras" }), "30000");
    await user.type(form.getByRole("textbox", { name: "Verbrauch" }), "6,5");
    await user.click(form.getByRole("button", { name: "eigenes Angebot eintragen" }));
    await waitFor(() =>
      expect(form.getByTestId("computed-installment")).toHaveTextContent("452,89"),
    );
    await user.click(form.getByRole("button", { name: "Rate aus Angebot übernehmen" }));
    expect(form.getByRole("textbox", { name: "Rate laut Angebot" })).toHaveValue("452,89");
  });

  it("saves and starts the next car with make, dealer and running costs kept", async () => {
    const user = userEvent.setup();
    const api = carApi(CARS, {
      "POST /car-costs/candidates": async (request) =>
        Response.json(car(10, (await request.clone().json()) as CarInput), { status: 201 }),
    });
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    await user.click(screen.getByRole("button", { name: "Auto hinzufügen" }));
    const form = within(screen.getByRole("complementary", { name: "Auto hinzufügen" }));

    await user.click(form.getByRole("button", { name: "Speichern" }));
    expect(form.getByText("Bitte die Marke eingeben.")).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/car-costs/candidates")).toHaveLength(0);

    await user.type(form.getByRole("combobox", { name: "Marke" }), "Testmarke");
    await user.type(form.getByRole("textbox", { name: "Modell" }), "Kombi");
    await user.type(form.getByRole("textbox", { name: "Händler" }), "Autohaus West");
    await user.type(form.getByRole("textbox", { name: "Angebotspreis inkl. Extras" }), "30000");
    await user.type(form.getByRole("textbox", { name: "Verbrauch" }), "6,5");
    await user.type(form.getByRole("textbox", { name: "Versicherung" }), "600");
    await user.click(form.getByRole("button", { name: "Speichern & nächstes" }));

    expect(
      await form.findByText("„Testmarke Kombi“ gespeichert. Nächstes Auto:"),
    ).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/car-costs/candidates");
    expect(await post!.json()).toMatchObject({
      make: "Testmarke",
      price: 3000000,
      insurancePerYear: 60000,
      acquisition: { kind: "standard" },
    });
    expect(form.getByRole("combobox", { name: "Marke" })).toHaveValue("Testmarke");
    expect(form.getByRole("textbox", { name: "Händler" })).toHaveValue("Autohaus West");
    expect(form.getByRole("textbox", { name: "Versicherung" })).toHaveValue("600");
    expect(form.getByRole("textbox", { name: "Modell" })).toHaveValue("");
  });

  it("shows the server's field errors", async () => {
    const user = userEvent.setup();
    carApi(CARS, {
      "PUT /car-costs/candidates/1": () =>
        Response.json(
          {
            type: "/problems/validation",
            title: "Ungültig",
            status: 400,
            code: "VALIDATION",
            detail: "Eingaben prüfen",
            errors: [{ field: "price", message: "Preis zu hoch." }],
          },
          { status: 400, headers: { "Content-Type": "application/problem+json" } },
        ),
    });
    renderAt("/autokosten?edit=1");
    const panel = await screen.findByRole("complementary", { name: "Volta E3" });
    await user.click(within(panel).getByRole("button", { name: "Speichern" }));
    expect(await within(panel).findByText("Preis zu hoch.")).toBeInTheDocument();
    expect(
      within(panel).queryByRole("button", { name: "Speichern & nächstes" }),
    ).not.toBeInTheDocument();
  });

  it("edits a custom field list from the form", async () => {
    const user = userEvent.setup();
    const api = carApi(CARS, {
      "PUT /car-costs/fields": () => Response.json({ fields: FIELDS.slice(0, 1) }),
    });
    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    await user.click(screen.getByRole("button", { name: "Auto hinzufügen" }));
    await user.click(screen.getByRole("button", { name: "Felder verwalten (2 von 20)" }));
    const sheet = await screen.findByRole("dialog", { name: "Eigene Felder" });
    await user.click(within(sheet).getByRole("button", { name: "Feld Farbe entfernen" }));
    expect(confirm).toHaveBeenCalledWith(
      "Feld „Farbe“ löschen? Die Werte bei 1 Auto gehen verloren.",
    );
    await user.click(within(sheet).getByRole("button", { name: "Felder speichern" }));
    expect(await screen.findByText("Eigene Felder gespeichert.")).toBeInTheDocument();
    const [put] = requestsTo(api, "PUT", "/car-costs/fields");
    expect(await put!.json()).toEqual({
      fields: [{ id: 1, name: "Anhängelast", kind: "number", unit: "kg" }],
    });
  });

  it("saves the comparison parameters after typing", async () => {
    const user = userEvent.setup();
    const api = carApi(CARS, {
      "PUT /car-costs/settings": async (request) => Response.json(await request.clone().json()),
    });
    renderAt("/autokosten");
    await screen.findByRole("table", { name: "Autos" });
    const km = screen.getByRole("textbox", { name: "Fahrleistung" });
    await user.clear(km);
    await user.type(km, "20000");
    expect(
      await screen.findByText("Gespeichert, die Liste ist neu berechnet.", {}, { timeout: 3000 }),
    ).toBeInTheDocument();
    const puts = requestsTo(api, "PUT", "/car-costs/settings");
    expect(((await puts.at(-1)!.json()) as { kmPerYear: number }).kmPerYear).toBe(20000);
  });
});

describe("car list (phone)", () => {
  it("shows cards, the filter sheet and the compare bar", async () => {
    const user = userEvent.setup();
    carApi();
    renderAt("/autokosten");
    const cards = await screen.findByRole("list", { name: "Autos" });
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(within(cards).getAllByRole("listitem")).toHaveLength(3);
    expect(within(cards).getAllByRole("listitem")[0]).toHaveTextContent("günstigster");
    expect(screen.getByRole("button", { name: "+ Auto" })).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Filter" }));
    const sheet = await screen.findByRole("dialog", { name: "Filter & Sortierung" });
    await user.selectOptions(within(sheet).getByRole("combobox", { name: "Zustand" }), "used");
    await user.click(within(sheet).getByRole("button", { name: "1 von 3 Autos zeigen" }));
    expect(screen.getByRole("button", { name: "Filter (1)" })).toBeInTheDocument();

    await user.click(screen.getByRole("checkbox", { name: "Brennwerk Tourer 1.5 vergleichen" }));
    const bar = screen.getByRole("region", { name: "Auswahl" });
    expect(bar).toHaveTextContent("1 ausgewählt");
    await user.click(within(bar).getByRole("button", { name: "Leeren" }));
    expect(screen.queryByRole("region", { name: "Auswahl" })).not.toBeInTheDocument();
  });
});

describe("comparison", () => {
  const comparisonApi = () =>
    carApi(CARS, {
      "GET /car-costs/comparison": () =>
        Response.json({
          settings: SETTINGS,
          cars: [
            { car: CARS[0], details: details() },
            {
              car: CARS[2],
              details: details({
                breakdown: [
                  { kind: "leasing", label: "Leasing", amount: 50000 },
                  { kind: "insurance", label: "Versicherung", amount: 8000 },
                  { kind: "extra", label: "Stellplatz", amount: 5000 },
                ],
                oneOffs: [
                  { kind: "special_payment", label: "Sonderzahlung", amount: 300000, month: 0 },
                ],
              }),
            },
          ],
        }),
    });

  it("compares the cars side by side with the best values marked", async () => {
    wide();
    const api = comparisonApi();
    renderAt("/autokosten/vergleich?ids=1,3");
    expect(await screen.findByRole("heading", { name: "Vergleich: 2 Autos" })).toBeInTheDocument();
    const [request] = requestsTo(api, "GET", "/car-costs/comparison");
    expect(new URL(request!.url).searchParams.getAll("ids")).toEqual(["1", "3"]);

    const full = screen.getByRole("row", { name: /Vollkosten \/ Monat/ });
    expect(full).toHaveTextContent("günstigster");
    expect(full).toHaveTextContent("+200,00 € ggü. günstigstem");
    expect(within(full).getAllByText("bester Wert")).toHaveLength(1);
    expect(screen.getByRole("row", { name: /Wertverlust \/ Leasing/ })).toHaveTextContent("500,00");
    expect(screen.getByRole("row", { name: /^Stellplatz/ })).toHaveTextContent("–");
    expect(screen.getByRole("row", { name: /Einmalig/ })).toHaveTextContent("Sonderzahlung");
    expect(screen.getByRole("row", { name: /Leistung/ })).toHaveTextContent("bester Wert");
    expect(screen.getByRole("row", { name: /Anhängelast \(eigenes Feld\)/ })).toBeInTheDocument();
    expect(screen.getByText(/Hybrida Plus: Mehrkilometer/)).toBeInTheDocument();

    const edit = screen.getAllByRole("link", { name: "Bearbeiten" })[0]!;
    expect(edit).toHaveAttribute("href", "/autokosten?edit=1");
  });

  it("shows a card per car on the phone", async () => {
    comparisonApi();
    renderAt("/autokosten/vergleich?ids=1,3");
    expect(await screen.findByRole("heading", { name: "Volta E3" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Hybrida Plus" })).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("explains an empty selection and reports an unknown car", async () => {
    carApi(CARS, {
      "GET /car-costs/comparison": () => problem(404, "CAR_NOT_FOUND", "Auto 99 gibt es nicht."),
    });
    const { unmount } = renderAt("/autokosten/vergleich");
    expect(await screen.findByText("Keine Autos gewählt")).toBeInTheDocument();
    unmount();
    renderAt("/autokosten/vergleich?ids=99");
    expect(await screen.findByText("Vergleich nicht geladen")).toBeInTheDocument();
  });
});

describe("navigation", () => {
  it("puts Autokosten between Sparplan and Wunschliste and reaches it from the more page", async () => {
    wide();
    carApi();
    renderAt("/autokosten");
    const nav = await screen.findByRole("navigation", { name: "Hauptnavigation" });
    const labels = within(nav)
      .getAllByRole("link")
      .map((link) => link.textContent);
    const at = labels.indexOf("Autokosten");
    expect(labels[at - 1]).toBe("Sparplan");
    expect(labels[at + 1]).toBe("Wunschliste");
    expect(within(nav).getByRole("link", { name: "Autokosten" })).toHaveAttribute(
      "aria-current",
      "page",
    );
  });

  it("is listed on the more page", async () => {
    carApi();
    renderAt("/mehr");
    const links = await screen.findAllByRole("link", { name: /Autokosten/ });
    for (const link of links) expect(link).toHaveAttribute("href", "/autokosten");
  });
});
