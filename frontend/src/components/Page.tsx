import type { ReactNode } from "react";

type PageHeaderProps = {
  title: string;
  /** Small line above the title, e.g. "Privat · Januar bis November 2026". */
  context?: ReactNode;
  /** Controls on the right (year select, scope switch, buttons); they wrap below on phones. */
  actions?: ReactNode;
};

/** Page head as in the WP-18 screens. Also sets the document title. */
export function PageHeader({ title, context, actions }: PageHeaderProps) {
  return (
    <header className="app-page-header">
      <title>{`${title} · FinanceFlow`}</title>
      <div>
        {context && <div className="text-small ff-muted">{context}</div>}
        <h1 className="text-title app-page-header__title">{title}</h1>
      </div>
      {actions && <div className="app-page-header__actions">{actions}</div>}
    </header>
  );
}

type StateProps = { title: string; children?: ReactNode; action?: ReactNode };

/** Empty, loading and error states share one quiet layout. */
function StateMessage({
  title,
  children,
  action,
  role,
}: StateProps & { role?: "status" | "alert" }) {
  return (
    <div className="ff-card app-state" role={role}>
      <p className="text-body-strong app-state__title">{title}</p>
      {children && <p className="ff-muted app-state__text">{children}</p>}
      {action}
    </div>
  );
}

export function EmptyState(props: StateProps) {
  return <StateMessage {...props} />;
}

export function LoadingState({ label = "Lädt …" }: { label?: string }) {
  return <StateMessage title={label} role="status" />;
}

export function ErrorState(props: StateProps) {
  return <StateMessage {...props} role="alert" />;
}
