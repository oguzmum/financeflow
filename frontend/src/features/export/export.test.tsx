import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { afterEach, describe, expect, it, vi } from "vitest";
import { App } from "../../App";
import { fakeApi } from "../../test/fakeApi";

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

afterEach(() => vi.unstubAllGlobals());

describe("export page", () => {
  it("offers CSV and JSON as dated downloads", () => {
    fakeApi({});
    renderAt("/export");
    expect(screen.getByRole("heading", { level: 1, name: "Export" })).toBeInTheDocument();

    const csv = screen.getByRole("link", { name: "CSV herunterladen" });
    expect(new URL(csv.getAttribute("href")!).pathname).toBe("/api/export/csv");
    expect(csv.getAttribute("download")).toMatch(/^financeflow-export-\d{4}-\d{2}-\d{2}\.zip$/);
    const json = screen.getByRole("link", { name: "JSON herunterladen" });
    expect(new URL(json.getAttribute("href")!).pathname).toBe("/api/export/json");
  });

  it("is listed under Verwaltung", () => {
    fakeApi({});
    renderAt("/mehr");
    expect(within(screen.getByRole("main")).getByRole("link", { name: "Export" })).toHaveAttribute(
      "href",
      "/export",
    );
  });
});
