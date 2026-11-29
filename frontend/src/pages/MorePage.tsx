import { Link } from "react-router";
import { VersionInfo } from "../app/AppShell";
import { BackupDetails } from "../app/backup";
import { type NavItem, ROUTES, SIDEBAR_ADMIN } from "../app/navigation";
import { Icon, PageHeader } from "../components";

const EVALUATION: readonly NavItem[] = [
  { to: ROUTES.expenses, label: "Ausgaben", icon: "expenses" },
  { to: ROUTES.income, label: "Einnahmen", icon: "income" },
  { to: ROUTES.statistics, label: "Statistik", icon: "statistics" },
];

const PLANNING: readonly NavItem[] = [
  { to: ROUTES.standingOrders, label: "Daueraufträge", icon: "standingOrders" },
  { to: ROUTES.balances, label: "Kontostände", icon: "balances" },
  { to: ROUTES.projection, label: "Prognose", icon: "projection" },
  { to: ROUTES.financings, label: "Finanzierungen", icon: "financing" },
  { to: ROUTES.depot, label: "Depot", icon: "depot" },
  { to: ROUTES.savingsPlan, label: "Sparplan", icon: "savings" },
  { to: ROUTES.carCosts, label: "Autokosten", icon: "car" },
  { to: ROUTES.wishlist, label: "Wunschliste", icon: "wishlist" },
];

function LinkList({ title, items }: { title: string; items: readonly NavItem[] }) {
  return (
    <section className="app-more">
      <h2 className="text-label ff-muted app-more__title">{title}</h2>
      <ul className="ff-card app-more__list">
        {items.map((item) => (
          <li key={item.to}>
            <Link to={item.to} className="app-more__link">
              <Icon name={item.icon} />
              <span>{item.label}</span>
              <Icon name="chevron" className="app-more__chevron" />
            </Link>
          </li>
        ))}
      </ul>
    </section>
  );
}

/** Mobile "Mehr" tab (WP-18): everything that has no tab of its own. Desktop has it all in the sidebar. */
export function MorePage() {
  return (
    <>
      <PageHeader title="Mehr" />
      <LinkList title="Auswertung" items={EVALUATION} />
      <LinkList title="Planung" items={PLANNING} />
      <LinkList title="Verwaltung" items={SIDEBAR_ADMIN} />
      <BackupDetails />
      <VersionInfo />
    </>
  );
}
