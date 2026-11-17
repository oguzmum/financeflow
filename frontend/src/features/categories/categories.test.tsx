import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { Category } from "../../api/types";
import { ACCOUNTS, TREES, fakeApi, problem, requestsTo } from "../../test/fakeApi";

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
  "GET /system/info": () => Response.json({ name: "FinanceFlow", version: "test" }),
  "GET /accounts": () => Response.json(ACCOUNTS),
  "GET /categories": () => Response.json(TREES),
};

const tree = () => screen.getByRole("list", { name: /^Kategorien für/ });

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("categories page", () => {
  it("shows the expense tree with cost types and archived entries, then the income tree", async () => {
    const user = userEvent.setup();
    fakeApi(base);
    renderAt("/kategorien");

    await screen.findByRole("button", { name: "Lebensmittel bearbeiten" });
    expect(
      within(tree()).getByRole("button", { name: "Supermarkt bearbeiten" }),
    ).toBeInTheDocument();
    expect(within(tree()).getAllByText("Fixkosten")).toHaveLength(2);
    expect(within(tree()).getByText("Archiviert")).toBeInTheDocument();
    // An archived main category offers no new subcategory
    expect(
      screen.queryByRole("button", { name: "Unterkategorie für Zeitschrift anlegen" }),
    ).toBeNull();

    await user.click(
      screen.getByRole("button", { name: "Unterkategorien von Lebensmittel verbergen" }),
    );
    expect(screen.queryByRole("button", { name: "Supermarkt bearbeiten" })).not.toBeInTheDocument();
    expect(within(tree()).getByText("· 2 Unterkategorien")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Einnahmen" }));
    expect(screen.getByRole("list", { name: "Kategorien für Einnahmen" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Gehalt bearbeiten" })).toBeInTheDocument();
    expect(screen.queryByText("Fixkosten")).not.toBeInTheDocument();
  });

  it("creates an expense main category with a cost type", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /categories": async (request) => {
        const body = (await request.clone().json()) as Category;
        return Response.json(
          { ...body, id: 50, archived: false, subcategories: [] },
          { status: 201 },
        );
      },
    });
    renderAt("/kategorien");
    await user.click(
      await within(screen.getByRole("main")).findByRole("button", {
        name: "Hauptkategorie anlegen",
      }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Hauptkategorie anlegen" });

    await user.type(within(sheet).getByLabelText("Name"), "Auto/Bahn");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));
    expect(
      within(sheet).getByText("Ein Kategoriename darf kein „/“ enthalten."),
    ).toBeInTheDocument();
    expect(requestsTo(api, "POST", "/categories")).toHaveLength(0);

    await user.clear(within(sheet).getByLabelText("Name"));
    await user.type(within(sheet).getByLabelText("Name"), "Mobilität");
    await user.click(within(sheet).getByRole("button", { name: "Fixkosten" }));
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    expect(
      await screen.findByText("Kategorie „Mobilität“ angelegt.", {
        exact: false,
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const [post] = requestsTo(api, "POST", "/categories");
    expect(await post!.json()).toEqual({ name: "Mobilität", kind: "expense", costType: "fixed" });
  });

  it("creates a subcategory without a cost type", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "POST /categories": () =>
        Response.json(
          {
            id: 51,
            name: "Markt",
            kind: "expense",
            parentId: 10,
            archived: false,
            subcategories: [],
          },
          { status: 201 },
        ),
    });
    renderAt("/kategorien");
    await user.click(
      await screen.findByRole("button", { name: "Unterkategorie für Lebensmittel anlegen" }),
    );
    const sheet = await screen.findByRole("dialog", { name: "Unterkategorie anlegen" });

    expect(within(sheet).queryByRole("group", { name: "Kostenart" })).not.toBeInTheDocument();
    await user.type(within(sheet).getByLabelText("Name"), "Markt");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen" }));

    await screen.findByText(/angelegt/, { selector: ".app-status" });
    const [post] = requestsTo(api, "POST", "/categories");
    expect(await post!.json()).toEqual({ name: "Markt", kind: "expense", parentId: 10 });
  });

  it("sends only the changed fields", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PATCH /categories/20": async (request) =>
        Response.json({ ...TREES.expense[1], ...((await request.clone().json()) as object) }),
    });
    renderAt("/kategorien");
    await user.click(await screen.findByRole("button", { name: "Wohnen bearbeiten" }));
    const sheet = await screen.findByRole("dialog", { name: "Wohnen" });

    await user.click(within(sheet).getByRole("button", { name: "Variabel" }));
    await user.click(within(sheet).getByRole("button", { name: "Speichern" }));

    expect(
      await screen.findByText("„Wohnen“ gespeichert.", { exact: false, selector: ".app-status" }),
    ).toBeInTheDocument();
    const [patch] = requestsTo(api, "PATCH", "/categories/20");
    expect(await patch!.json()).toEqual({ costType: "variable" });
  });

  it("archives and restores", async () => {
    const user = userEvent.setup();
    const api = fakeApi({
      ...base,
      "PATCH /categories/12": () =>
        Response.json({ ...TREES.expense[0]!.subcategories[1], archived: true }),
      "PATCH /categories/30": () => Response.json({ ...TREES.expense[2], archived: false }),
    });
    renderAt("/kategorien");

    await user.click(await screen.findByRole("button", { name: "Bäckerei bearbeiten" }));
    await user.click(
      within(await screen.findByRole("dialog", { name: "Bäckerei" })).getByRole("button", {
        name: "Archivieren",
      }),
    );
    expect(
      await screen.findByText("„Bäckerei“ archiviert.", { exact: false, selector: ".app-status" }),
    ).toBeInTheDocument();
    expect(await requestsTo(api, "PATCH", "/categories/12")[0]!.json()).toEqual({ archived: true });

    await user.click(screen.getByRole("button", { name: "Zeitschrift bearbeiten" }));
    await user.click(
      within(await screen.findByRole("dialog", { name: "Zeitschrift" })).getByRole("button", {
        name: "Wiederherstellen",
      }),
    );
    expect(
      await screen.findByText("„Zeitschrift“ ist wieder auswählbar.", {
        exact: false,
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    expect(await requestsTo(api, "PATCH", "/categories/30")[0]!.json()).toEqual({
      archived: false,
    });
  });

  it("blocks deleting a main category with subcategories and explains a refused delete", async () => {
    const user = userEvent.setup();
    fakeApi({
      ...base,
      "DELETE /categories/11": () =>
        problem(
          409,
          "CATEGORY_IN_USE",
          "Die Kategorie „Supermarkt“ hat Buchungen. Archiviere sie stattdessen.",
        ),
    });
    renderAt("/kategorien");

    await user.click(await screen.findByRole("button", { name: "Lebensmittel bearbeiten" }));
    let sheet = await screen.findByRole("dialog", { name: "Lebensmittel" });
    expect(within(sheet).getByRole("button", { name: "Löschen" })).toBeDisabled();
    await user.click(within(sheet).getByRole("button", { name: "Abbrechen" }));

    await user.click(screen.getByRole("button", { name: "Supermarkt bearbeiten" }));
    sheet = await screen.findByRole("dialog", { name: "Supermarkt" });
    await user.click(within(sheet).getByRole("button", { name: "Löschen" }));
    await user.click(within(sheet).getByRole("button", { name: "Wirklich löschen?" }));
    expect(await within(sheet).findByRole("alert")).toHaveTextContent("hat Buchungen");
  });
});
