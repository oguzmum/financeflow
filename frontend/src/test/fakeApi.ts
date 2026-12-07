import { vi } from "vitest";
import type { Account, Booking, CategoryTrees } from "../api/types";

/** Fictional master data for UI tests (the repo is public: no real names or amounts). */
export const ACCOUNTS: Account[] = [
  {
    id: 1,
    name: "Girokonto",
    kind: "checking",
    scope: "private",
    balance: 120000,
    annualCostsReserve: false,
  },
  {
    id: 2,
    name: "Tagesgeld",
    kind: "savings",
    scope: "private",
    balance: 500000,
    annualCostsReserve: true,
    parentId: 1,
  },
  {
    id: 3,
    name: "Bargeld",
    kind: "cash",
    scope: "private",
    balance: 5000,
    annualCostsReserve: false,
  },
  {
    id: 4,
    name: "Altkonto",
    kind: "checking",
    scope: "private",
    balance: 0,
    annualCostsReserve: false,
    closedOn: "2024-01-31",
  },
];

export const TREES: CategoryTrees = {
  expense: [
    {
      id: 10,
      name: "Lebensmittel",
      kind: "expense",
      costType: "variable",
      archived: false,
      subcategories: [
        {
          id: 11,
          name: "Supermarkt",
          kind: "expense",
          parentId: 10,
          archived: false,
          subcategories: [],
        },
        {
          id: 12,
          name: "Bäckerei",
          kind: "expense",
          parentId: 10,
          archived: false,
          subcategories: [],
        },
      ],
    },
    {
      id: 20,
      name: "Wohnen",
      kind: "expense",
      costType: "fixed",
      archived: false,
      subcategories: [],
    },
    {
      id: 30,
      name: "Zeitschrift",
      kind: "expense",
      costType: "fixed",
      archived: true,
      subcategories: [],
    },
  ],
  income: [{ id: 40, name: "Gehalt", kind: "income", archived: false, subcategories: [] }],
};

export function booking(partial: Partial<Booking> & Pick<Booking, "id">): Booking {
  return {
    kind: "expense",
    date: "2026-11-15",
    amount: 4290,
    account: { id: 1, name: "Girokonto" },
    category: { id: 11, main: "Lebensmittel", subcategory: "Supermarkt" },
    ...partial,
  };
}

/** `GET /system/info`; capture is on unless a test switches it off (WP-53), as in the tests before the toggle. */
export const systemInfo = (captureEnabled = true, version = "test") =>
  Response.json({
    name: "FinanceFlow",
    version,
    capture: captureEnabled ? { enabled: true, enabledSince: "2026-01-01" } : { enabled: false },
  });

type Handler = (request: Request, url: URL) => Response | Promise<Response>;

/**
 * Stubs `fetch` with route handlers keyed by "METHOD /path" (path without `/api`). Unmatched requests answer 404,
 * except `GET /system/info`, which answers {@link systemInfo} with capture on.
 * Returns the mock so tests can inspect the requests.
 */
export function fakeApi(routes: Record<string, Handler>) {
  const mock = vi.fn(async (input: Request) => {
    const url = new URL(input.url);
    const key = `${input.method} ${url.pathname.replace(/^\/api/, "")}`;
    const handler = routes[key] ?? (key === "GET /system/info" ? () => systemInfo() : undefined);
    if (!handler) return new Response(null, { status: 404 });
    return handler(input, url);
  });
  vi.stubGlobal("fetch", mock);
  return mock;
}

/** The requests the fake received for "METHOD /path". */
export function requestsTo(
  mock: ReturnType<typeof fakeApi>,
  method: string,
  path: string,
): Request[] {
  return mock.mock.calls
    .map(([request]) => request)
    .filter(
      (request) => request.method === method && new URL(request.url).pathname === `/api${path}`,
    );
}

export const problem = (status: number, code: string, detail: string) =>
  Response.json(
    { type: "/problems/rule-violation", title: "Regel verletzt", status, code, detail },
    { status, headers: { "Content-Type": "application/problem+json" } },
  );
