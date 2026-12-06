import { Link, NavLink, Outlet, useLocation } from "react-router";
import { Icon } from "../components";
import { BackupBanner } from "./backup";
import { CaptureProvider, useCapture } from "./capture";
import { BOTTOM_TABS, type NavItem, SIDEBAR_ADMIN, SIDEBAR_MAIN, isInSection } from "./navigation";
import { useCaptureEnabled, useSystemInfo } from "./systemInfo";

/**
 * App frame (WP-18): sidebar from tablet width up, bottom bar with capture button on phones. Both capture buttons
 * only while capture is on (WP-53).
 */
export function AppShell() {
  return (
    <CaptureProvider>
      <div className="app">
        <a className="app-skip" href="#main">
          Zum Inhalt springen
        </a>
        <Sidebar />
        <main id="main" className="app-main" tabIndex={-1}>
          <BackupBanner />
          <Outlet />
        </main>
        <BottomNav />
      </div>
    </CaptureProvider>
  );
}

function SidebarLink({ item }: { item: NavItem }) {
  return (
    <NavLink to={item.to} end={item.to === "/"}>
      <Icon name={item.icon} />
      <span>{item.label}</span>
    </NavLink>
  );
}

function Sidebar() {
  const { openCapture } = useCapture();
  const capture = useCaptureEnabled();
  return (
    <nav className="ff-sidebar app-sidebar" aria-label="Hauptnavigation">
      <Link className="ff-sidebar__brand app-brand" to="/">
        FinanceFlow
      </Link>
      {capture && (
        <button type="button" className="ff-btn ff-btn--primary" onClick={openCapture}>
          <Icon name="plus" className="app-btn-icon" />
          Buchung erfassen
        </button>
      )}
      {SIDEBAR_MAIN.map((item) => (
        <SidebarLink key={item.to} item={item} />
      ))}
      <div className="ff-sidebar__section">Verwaltung</div>
      {SIDEBAR_ADMIN.map((item) => (
        <SidebarLink key={item.to} item={item} />
      ))}
      <VersionInfo />
    </nav>
  );
}

function BottomNav() {
  const { openCapture } = useCapture();
  const capture = useCaptureEnabled();
  const { pathname } = useLocation();
  const tab = (item: (typeof BOTTOM_TABS)[number]) => (
    <Link
      key={item.to}
      to={item.to}
      aria-current={item.activeFor.some((path) => isInSection(pathname, path)) ? "page" : undefined}
    >
      <Icon name={item.icon} />
      <span>{item.label}</span>
    </Link>
  );
  return (
    <nav
      className={`ff-bottomnav app-bottomnav${capture ? "" : " app-bottomnav--no-fab"}`}
      aria-label="Hauptnavigation mobil"
    >
      {BOTTOM_TABS.slice(0, 2).map(tab)}
      {capture && (
        <button
          type="button"
          className="ff-fab"
          aria-label="Buchung erfassen"
          onClick={openCapture}
        >
          <Icon name="plus" />
        </button>
      )}
      {BOTTOM_TABS.slice(2).map(tab)}
    </nav>
  );
}

/** Version and server state at the bottom of the sidebar (and on the more page). */
export function VersionInfo() {
  const info = useSystemInfo();
  return (
    <p className="text-small ff-muted app-version" data-testid="version">
      {info.isPending && "Verbinde …"}
      {info.isError && "Server nicht erreichbar"}
      {info.data && `Version ${info.data.version}`}
    </p>
  );
}
