import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import type { Category, RestructurePreview } from "../../api/types";
import { ACCOUNTS, TREES, booking, fakeApi, problem, requestsTo } from "../../test/fakeApi";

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

const preview = (partial: Partial<RestructurePreview> = {}): RestructurePreview => ({
  source: { id: 11, name: "Lebensmittel › Supermarkt" },
  target: { id: 20, name: "Wohnen" },
  bookings: { count: 312, sum: 123_456, first: "2020-01-02", last: "2026-11-01" },
  standingOrders: 1,
  financings: 0,
  subcategories: [],
  costTypeChange: { bookings: 312, from: "variable", to: "fixed" },
  shiftingMains: ["Lebensmittel", "Wohnen"],
  sourceDeleted: true,
  ...partial,
});

async function openRestructure(name: string, action: string) {
  const user = userEvent.setup();
  await user.click(await screen.findByRole("button", { name: `${name} bearbeiten` }));
  const edit = await screen.findByRole("dialog", { name });
  await user.click(within(edit).getByRole("button", { name: action }));
  return user;
}

const optionValues = (select: HTMLElement) =>
  within(select)
    .getAllByRole("option")
    .map((option) => (option as HTMLOptionElement).value)
    .filter((value) => value !== "");

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("category restructuring", () => {
  it("merges after a preview and the typed name", async () => {
    const api = fakeApi({
      ...base,
      "POST /categories/11/merge": async (request) => {
        const body = (await request.clone().json()) as { dryRun: boolean };
        return Response.json(preview({ sourceDeleted: body.dryRun || true }));
      },
    });
    renderAt("/kategorien");
    const user = await openRestructure("Supermarkt", "Zusammenführen …");
    const sheet = await screen.findByRole("dialog", { name: "„Supermarkt“ zusammenführen" });

    const picker = within(sheet).getByLabelText("Zusammenführen mit");
    // the source is excluded, its main category and the sibling are offered, archived ones aren't
    expect(optionValues(picker)).toEqual(["10", "12", "20"]);
    await user.selectOptions(picker, "20");

    expect(
      await within(sheet).findByText("312 Buchungen wechseln von variabel zu fix"),
    ).toBeVisible();
    expect(within(sheet).getByText(/Summen von „Lebensmittel“ und „Wohnen“/)).toBeVisible();
    const button = within(sheet).getByRole("button", { name: "Zusammenführen" });
    expect(button).toBeDisabled();

    await user.type(within(sheet).getByLabelText("Zum Bestätigen „Supermarkt“ eintippen"), "Super");
    expect(button).toBeDisabled();
    await user.type(within(sheet).getByLabelText("Zum Bestätigen „Supermarkt“ eintippen"), "markt");
    expect(button).toBeEnabled();
    await user.click(button);

    expect(
      await screen.findByText("312 Buchungen nach „Wohnen“ verschoben, „Supermarkt“ gelöscht.", {
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const posts = requestsTo(api, "POST", "/categories/11/merge");
    expect(await posts[0]!.json()).toEqual({ targetId: 20, dryRun: true });
    expect(await posts[posts.length - 1]!.json()).toEqual({
      targetId: 20,
      dryRun: false,
      expected: { bookingCount: 312, bookingSum: 123_456, standingOrders: 1, financings: 0 },
    });
  });

  it("offers only main categories as merge target for a main with subcategories", async () => {
    fakeApi(base);
    renderAt("/kategorien");
    await openRestructure("Lebensmittel", "Zusammenführen …");
    const sheet = await screen.findByRole("dialog", { name: "„Lebensmittel“ zusammenführen" });
    expect(optionValues(within(sheet).getByLabelText("Zusammenführen mit"))).toEqual(["20"]);
  });

  it("shows a stale preview's 409 and loads the preview again", async () => {
    let calls = 0;
    fakeApi({
      ...base,
      "POST /categories/11/merge": async (request) => {
        const body = (await request.clone().json()) as { dryRun: boolean };
        calls += 1;
        return body.dryRun
          ? Response.json(preview())
          : problem(409, "CATEGORY_CHANGED", "Die Daten haben sich seit der Vorschau geändert.");
      },
    });
    renderAt("/kategorien");
    const user = await openRestructure("Supermarkt", "Zusammenführen …");
    const sheet = await screen.findByRole("dialog", { name: "„Supermarkt“ zusammenführen" });
    await user.selectOptions(within(sheet).getByLabelText("Zusammenführen mit"), "20");
    await user.type(
      await within(sheet).findByLabelText("Zum Bestätigen „Supermarkt“ eintippen"),
      "Supermarkt",
    );
    await user.click(within(sheet).getByRole("button", { name: "Zusammenführen" }));
    expect(await within(sheet).findByText(/seit der Vorschau geändert/)).toBeVisible();
    expect(calls).toBeGreaterThanOrEqual(3); // dry run, rejected apply, fresh dry run
  });

  it("moves a subcategory and points to merge on a name clash", async () => {
    const trees = structuredClone(TREES);
    trees.expense[1]!.subcategories = [
      {
        id: 21,
        name: "supermarkt",
        kind: "expense",
        parentId: 20,
        archived: false,
        subcategories: [],
      },
    ];
    fakeApi({ ...base, "GET /categories": () => Response.json(trees) });
    renderAt("/kategorien");
    const user = await openRestructure("Bäckerei", "Verschieben …");
    let sheet = await screen.findByRole("dialog", { name: "„Bäckerei“ verschieben" });
    expect(optionValues(within(sheet).getByLabelText("Neue Hauptkategorie"))).toEqual(["20"]);
    await user.click(within(sheet).getByRole("button", { name: "Abbrechen" }));

    await openRestructure("Supermarkt", "Verschieben …");
    sheet = await screen.findByRole("dialog", { name: "„Supermarkt“ verschieben" });
    await user.selectOptions(within(sheet).getByLabelText("Neue Hauptkategorie"), "20");
    expect(within(sheet).getByRole("alert")).toHaveTextContent("Stattdessen zusammenführen?");
    expect(within(sheet).getByRole("button", { name: "Verschieben" })).toBeDisabled();

    await user.click(within(sheet).getByRole("button", { name: "Zusammenführen …" }));
    sheet = await screen.findByRole("dialog", { name: "„Supermarkt“ zusammenführen" });
    expect(within(sheet).getByLabelText("Zusammenführen mit")).toHaveValue("21");
  });

  it("re-assigns the ticked bookings with a live sum", async () => {
    const own = [
      booking({ id: 1, amount: 1_000, note: "Kino", category: { id: 10, main: "Lebensmittel" } }),
      booking({ id: 2, amount: 2_500, note: "Kino", category: { id: 10, main: "Lebensmittel" } }),
      booking({ id: 3, amount: 400, note: "Brot", category: { id: 10, main: "Lebensmittel" } }),
    ];
    const api = fakeApi({
      ...base,
      "GET /bookings": () => Response.json({ items: own }),
      "POST /bookings/reassign-category": async (request) => {
        const body = (await request.clone().json()) as { bookingIds: number[] };
        return Response.json(
          preview({
            source: { id: 10, name: "Lebensmittel" },
            target: { id: 12, name: "Lebensmittel › Bäckerei" },
            bookings: { count: body.bookingIds.length, sum: 400 },
            standingOrders: 0,
            costTypeChange: undefined,
            shiftingMains: [],
            sourceDeleted: false,
          }),
        );
      },
    });
    renderAt("/kategorien");
    const user = await openRestructure("Lebensmittel", "Buchungen umbuchen …");
    const sheet = await screen.findByRole("dialog", {
      name: "Buchungen von „Lebensmittel“ umbuchen",
    });

    const list = await within(sheet).findByRole("list", { name: "Buchungen zum Umbuchen" });
    expect(within(list).getAllByRole("checkbox")).toHaveLength(3);
    expect(within(sheet).getByText(/3 von 3 gewählt/)).toHaveTextContent("39,00 €");
    await user.click(within(sheet).getByRole("button", { name: "keine" }));
    expect(within(sheet).getByText(/0 von 3 gewählt/)).toBeInTheDocument();
    await user.click(within(list).getAllByRole("checkbox")[2]!);
    expect(within(sheet).getByText(/1 von 3 gewählt/)).toHaveTextContent("4,00 €");

    // exact category: only Lebensmittel's own bookings
    const [list1] = requestsTo(api, "GET", "/bookings");
    expect(new URL(list1!.url).searchParams.get("exactCategory")).toBe("true");
    expect(new URL(list1!.url).searchParams.get("categoryId")).toBe("10");

    const target = within(sheet).getByLabelText("Umbuchen nach");
    expect(optionValues(target)).toEqual(["11", "12", "20"]);
    await user.selectOptions(target, "12");
    await user.click(within(sheet).getByRole("button", { name: "Vorschau" }));
    await user.click(await within(sheet).findByRole("button", { name: "1 Buchung umbuchen" }));

    expect(
      await screen.findByText("1 Buchung nach „Lebensmittel › Bäckerei“ umgebucht.", {
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    const posts = requestsTo(api, "POST", "/bookings/reassign-category");
    expect(await posts[posts.length - 1]!.json()).toEqual({
      bookingIds: [3],
      targetCategoryId: 12,
      dryRun: false,
    });
  });

  it("splits in three steps: names, re-assign into them, archive", async () => {
    let next = 60;
    const created: Category[] = [];
    const api = fakeApi({
      ...base,
      "GET /bookings": () =>
        Response.json({ items: [booking({ id: 7, amount: 900, note: "Brötchen" })] }),
      "POST /categories": async (request) => {
        const body = (await request.clone().json()) as Category;
        const category = { ...body, id: next++, archived: false, subcategories: [] };
        created.push(category);
        return Response.json(category, { status: 201 });
      },
      "PATCH /categories/11": () =>
        Response.json({ ...TREES.expense[0]!.subcategories[0], archived: true }),
    });
    renderAt("/kategorien");
    const user = await openRestructure("Supermarkt", "Aufteilen …");
    const sheet = await screen.findByRole("dialog", { name: "„Supermarkt“ aufteilen" });
    const steps = within(sheet).getByRole("list", { name: "Schritte" });
    expect(within(steps).getByText("Neue Kategorien").closest("li")).toHaveAttribute(
      "aria-current",
      "step",
    );

    await user.type(within(sheet).getByLabelText("Neue Kategorie 1"), "Discounter");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen und weiter" }));
    expect(within(sheet).getByRole("alert")).toHaveTextContent("Mindestens zwei");
    await user.type(within(sheet).getByLabelText("Neue Kategorie 2"), "Biomarkt");
    await user.click(within(sheet).getByRole("button", { name: "Anlegen und weiter" }));

    // step 2: the target picker offers only the new categories
    const target = await within(sheet).findByLabelText("Umbuchen nach");
    expect(optionValues(target)).toEqual(["60", "61"]);
    expect(within(steps).getByText("Umbuchen").closest("li")).toHaveAttribute(
      "aria-current",
      "step",
    );
    expect(await within(sheet).findByText("Noch 1 Buchung in „Supermarkt“")).toBeVisible();
    const posts = requestsTo(api, "POST", "/categories");
    expect(await posts[0]!.json()).toEqual({ name: "Discounter", kind: "expense", parentId: 10 });

    await user.click(within(sheet).getByRole("button", { name: "Weiter zu Schritt 3" }));
    await user.click(within(sheet).getByRole("button", { name: "„Supermarkt“ archivieren" }));
    expect(
      await screen.findByText("Aufteilen abgeschlossen: „Supermarkt“ archiviert.", {
        selector: ".app-status",
      }),
    ).toBeInTheDocument();
    expect(created.map((c) => c.name)).toEqual(["Discounter", "Biomarkt"]);
  });
});
