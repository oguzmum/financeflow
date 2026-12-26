import { Navigate, Route, Routes } from "react-router";
import { AppShell } from "./app/AppShell";
import { ROUTES } from "./app/navigation";
import { AccountsPage } from "./features/accounts/AccountsPage";
import { BookingsPage } from "./features/bookings/BookingsPage";
import { CategoriesPage } from "./features/categories/CategoriesPage";
import { MorePage } from "./pages/MorePage";
import { MigrationPage } from "./features/migration/MigrationPage";
import { ExportPage } from "./features/export/ExportPage";
import { FinancingDetailPage } from "./features/financing/FinancingDetailPage";
import { RepaymentPage } from "./features/financing/RepaymentPage";
import { FinancingsPage } from "./features/financing/FinancingsPage";
import { NotFoundPage } from "./pages/PlaceholderPage";
import { OverviewPage } from "./features/reports/OverviewPage";
import { BalanceHistoryPage } from "./features/balances/BalanceHistoryPage";
import { ProjectionPage } from "./features/projection/ProjectionPage";
import { ReportPage } from "./features/reports/ReportPage";
import { StandingOrderDetailPage } from "./features/standing-orders/StandingOrderDetailPage";
import { StandingOrdersPage } from "./features/standing-orders/StandingOrdersPage";
import { StatisticsPage } from "./features/statistics/StatisticsPage";
import { WishlistPage } from "./features/wishlist/WishlistPage";
import { SavingsPlanPage } from "./features/savings-plan/SavingsPlanPage";
import { CarCostsPage } from "./features/car-costs/CarCostsPage";
import { ComparisonPage } from "./features/car-costs/ComparisonPage";
import { DepotPage } from "./features/portfolio/DepotPage";

const route = (path: string) => path.slice(1);

export function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<OverviewPage />} />
        <Route path={route(ROUTES.bookings)} element={<BookingsPage />} />
        <Route
          path={route(ROUTES.expenses)}
          element={<ReportPage key="expense" kind="expense" />}
        />
        <Route path={route(ROUTES.income)} element={<ReportPage key="income" kind="income" />} />
        <Route path={route(ROUTES.statistics)} element={<StatisticsPage />} />
        <Route path={route(ROUTES.accounts)} element={<AccountsPage />} />
        <Route path={route(ROUTES.categories)} element={<CategoriesPage />} />
        <Route path={route(ROUTES.import)} element={<MigrationPage />} />
        <Route path="migration" element={<Navigate to={ROUTES.import} replace />} />
        <Route path={route(ROUTES.export)} element={<ExportPage />} />
        <Route path={route(ROUTES.standingOrders)} element={<StandingOrdersPage />} />
        <Route path={`${route(ROUTES.standingOrders)}/:id`} element={<StandingOrderDetailPage />} />
        <Route path={route(ROUTES.projection)} element={<ProjectionPage />} />
        <Route path={route(ROUTES.balances)} element={<BalanceHistoryPage />} />
        <Route path={route(ROUTES.financings)} element={<FinancingsPage />} />
        <Route path={`${route(ROUTES.financings)}/:id`} element={<FinancingDetailPage />} />
        <Route path={`${route(ROUTES.financings)}/:id/sondertilgung`} element={<RepaymentPage />} />
        <Route path={route(ROUTES.wishlist)} element={<WishlistPage />} />
        <Route path={route(ROUTES.savingsPlan)} element={<SavingsPlanPage />} />
        <Route path={route(ROUTES.carCosts)} element={<CarCostsPage />} />
        <Route path={`${route(ROUTES.carCosts)}/vergleich`} element={<ComparisonPage />} />
        <Route path={route(ROUTES.depot)} element={<DepotPage />} />
        <Route path={route(ROUTES.more)} element={<MorePage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  );
}
