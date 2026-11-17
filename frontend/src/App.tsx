import { Route, Routes } from "react-router";
import { AppShell } from "./app/AppShell";
import { ROUTES } from "./app/navigation";
import { AccountsPage } from "./features/accounts/AccountsPage";
import { BookingsPage } from "./features/bookings/BookingsPage";
import { CategoriesPage } from "./features/categories/CategoriesPage";
import { MorePage } from "./pages/MorePage";
import { NotFoundPage, PlaceholderPage } from "./pages/PlaceholderPage";

const route = (path: string) => path.slice(1);

export function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<PlaceholderPage title="Übersicht" workPackage="WP-31" />} />
        <Route path={route(ROUTES.bookings)} element={<BookingsPage />} />
        <Route
          path={route(ROUTES.expenses)}
          element={<PlaceholderPage title="Ausgaben" workPackage="WP-31" />}
        />
        <Route
          path={route(ROUTES.income)}
          element={<PlaceholderPage title="Einnahmen" workPackage="WP-31" />}
        />
        <Route path={route(ROUTES.accounts)} element={<AccountsPage />} />
        <Route path={route(ROUTES.categories)} element={<CategoriesPage />} />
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
