import type { IconName } from "../components";

export type NavItem = { to: string; label: string; icon: IconName };

/** Routes of the MVP (German paths, as in the SPA forwarding comment of the backend). */
export const ROUTES = {
  overview: "/",
  bookings: "/buchungen",
  expenses: "/ausgaben",
  income: "/einnahmen",
  statistics: "/statistik",
  accounts: "/konten",
  categories: "/kategorien",
  import: "/import",
  export: "/export",
  wishlist: "/wunschliste",
  more: "/mehr",
  standingOrders: "/dauerauftraege",
  projection: "/prognose",
  balances: "/kontostaende",
  financings: "/finanzierungen",
  repaymentPlan: "/finanzierungen/tilgungsplan",
  savingsPlan: "/sparplan",
  carCosts: "/autokosten",
  depot: "/depot",
} as const;

/** Desktop sidebar: daily screens on top, master data and import under "Verwaltung" (WP-18). */
export const SIDEBAR_MAIN: readonly NavItem[] = [
  { to: ROUTES.overview, label: "Übersicht", icon: "overview" },
  { to: ROUTES.bookings, label: "Buchungen", icon: "bookings" },
  { to: ROUTES.expenses, label: "Ausgaben", icon: "expenses" },
  { to: ROUTES.income, label: "Einnahmen", icon: "income" },
  { to: ROUTES.statistics, label: "Statistik", icon: "statistics" },
  { to: ROUTES.standingOrders, label: "Daueraufträge", icon: "standingOrders" },
  { to: ROUTES.balances, label: "Kontostände", icon: "balances" },
  { to: ROUTES.projection, label: "Prognose", icon: "projection" },
  { to: ROUTES.financings, label: "Finanzierungen", icon: "financing" },
  { to: ROUTES.depot, label: "Depot", icon: "depot" },
  { to: ROUTES.savingsPlan, label: "Sparplan", icon: "savings" },
  { to: ROUTES.carCosts, label: "Autokosten", icon: "car" },
  { to: ROUTES.wishlist, label: "Wunschliste", icon: "wishlist" },
];

export const SIDEBAR_ADMIN: readonly NavItem[] = [
  { to: ROUTES.accounts, label: "Konten", icon: "accounts" },
  { to: ROUTES.categories, label: "Kategorien", icon: "categories" },
  { to: ROUTES.import, label: "Import", icon: "migration" },
  { to: ROUTES.export, label: "Export", icon: "export" },
];

/**
 * Mobile bottom bar (WP-18): two tabs, the capture button, two tabs. Each tab is active for a set of paths, so
 * "Auswertung" covers expenses and income and "Mehr" covers everything reached from the more page.
 */
export const BOTTOM_TABS: readonly (NavItem & { activeFor: readonly string[] })[] = [
  { to: ROUTES.overview, label: "Übersicht", icon: "overview", activeFor: [ROUTES.overview] },
  { to: ROUTES.bookings, label: "Buchungen", icon: "bookings", activeFor: [ROUTES.bookings] },
  {
    to: ROUTES.expenses,
    label: "Auswertung",
    icon: "expenses",
    activeFor: [ROUTES.expenses, ROUTES.income],
  },
  {
    to: ROUTES.more,
    label: "Mehr",
    icon: "more",
    activeFor: [
      ROUTES.more,
      ROUTES.statistics,
      ROUTES.accounts,
      ROUTES.categories,
      ROUTES.import,
      ROUTES.export,
      ROUTES.standingOrders,
      ROUTES.projection,
      ROUTES.balances,
      ROUTES.financings,
      ROUTES.wishlist,
      ROUTES.savingsPlan,
      ROUTES.carCosts,
      ROUTES.depot,
    ],
  },
];

/** True when `pathname` is `path` or below it (`/konten/3` is in `/konten`); `/` only matches itself. */
export function isInSection(pathname: string, path: string): boolean {
  if (path === "/") return pathname === "/";
  return pathname === path || pathname.startsWith(`${path}/`);
}
