import { Route, Routes } from "react-router";
import { AppShell } from "./app/AppShell";
import { ROUTES } from "./app/navigation";
import { MorePage } from "./pages/MorePage";
import { NotFoundPage, PlaceholderPage } from "./pages/PlaceholderPage";

const route = (path: string) => path.slice(1);

export function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<PlaceholderPage title="Übersicht" workPackage="WP-31" />} />
        <Route
          path={route(ROUTES.bookings)}
          element={<PlaceholderPage title="Buchungen" workPackage="WP-37" />}
        />
        <Route
          path={route(ROUTES.expenses)}
          element={<PlaceholderPage title="Ausgaben" workPackage="WP-31" />}
        />
        <Route
          path={route(ROUTES.income)}
          element={<PlaceholderPage title="Einnahmen" workPackage="WP-31" />}
        />
        <Route
          path={route(ROUTES.accounts)}
          element={<PlaceholderPage title="Konten" workPackage="WP-29" />}
        />
        <Route
          path={route(ROUTES.categories)}
          element={<PlaceholderPage title="Kategorien" workPackage="WP-29" />}
        />
        <Route
          path={route(ROUTES.migration)}
          element={<PlaceholderPage title="Migration" workPackage="WP-30" />}
        />
        <Route path={route(ROUTES.more)} element={<MorePage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
