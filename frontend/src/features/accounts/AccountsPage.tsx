import { useState } from "react";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { Account } from "../../api/types";
import {
  Amount,
  Button,
  EmptyState,
  ErrorState,
  LoadingState,
  PageHeader,
  Segmented,
  Sheet,
  Tag,
} from "../../components";
import { formatDate, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { AccountForm, CloseForm, CorrectionForm } from "./AccountForms";
import { ACCOUNT_KIND_LABEL, type AccountGroup, SCOPE_LABEL, cardBalance, overview } from "./model";
import { useCaptureEnabled } from "../../app/systemInfo";

type Tab = "edit" | "correct" | "close";

/** What the side panel (or sheet) shows: a new account, or one account with a tab. */
type Panel = { type: "create"; parentId?: number } | { type: "account"; id: number; tab: Tab };

const TAB_LABEL: Record<Tab, string> = {
  edit: "Bearbeiten",
  correct: "Saldo korrigieren",
  close: "Schließen",
};

/**
 * Account management (WP-18, FR-X-2, FR-ACC-*): cards per scope with sub-accounts, closed accounts listed
 * separately; create, edit, delete, close and balance correction in a side panel (sheet on narrow screens).
 */
export function AccountsPage() {
  const accounts = useAccounts();
  const [panel, setPanel] = useState<Panel>();
  const [status, setStatus] = useState<string>();
  const wide = useMediaQuery("(min-width: 1200px)");

  const list = accounts.data ?? [];
  const data = overview(list);
  const byId = new Map(list.map((account) => [account.id, account]));
  const selected = panel?.type === "account" ? byId.get(panel.id) : undefined;
  const parent = panel?.type === "create" && panel.parentId ? byId.get(panel.parentId) : undefined;

  const open = (next: Panel) => {
    setPanel(next);
    setStatus(undefined);
  };
  const done = (message?: string) => {
    setPanel(undefined);
    if (message) setStatus(message);
  };

  const title =
    panel?.type === "create"
      ? parent
        ? "Unterkonto anlegen"
        : "Konto anlegen"
      : selected
        ? selected.name
        : "";

  const content = panel && (
    <PanelContent
      key={panel.type === "create" ? `new-${panel.parentId ?? ""}` : `${panel.id}-${panel.tab}`}
      panel={panel}
      account={selected}
      parent={parent}
      accounts={list}
      onTab={(tab) => selected && open({ type: "account", id: selected.id, tab })}
      onDone={done}
    />
  );

  return (
    <>
      <PageHeader
        title="Konten"
        context={accounts.data && `${data.openCount} offen, ${data.closed.length} geschlossen`}
        actions={
          <Button variant="primary" onClick={() => open({ type: "create" })}>
            Konto anlegen
          </Button>
        }
      />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}

      <div className="app-split">
        <div className="app-split__main app-accounts">
          {accounts.isPending ? (
            <LoadingState />
          ) : accounts.isError ? (
            <ErrorState title="Konten nicht geladen">{errorMessage(accounts.error)}</ErrorState>
          ) : list.length === 0 ? (
            <EmptyState
              title="Noch keine Konten."
              action={
                <Button variant="primary" onClick={() => open({ type: "create" })}>
                  Erstes Konto anlegen
                </Button>
              }
            >
              Konten legt sonst der Import aus Money Manager an.
            </EmptyState>
          ) : (
            <>
              {data.sections.map((section) => (
                <section key={section.scope} className="app-accounts__section">
                  <div className="app-accounts__head">
                    <h2 className="text-heading app-accounts__title">
                      {SCOPE_LABEL[section.scope]}
                    </h2>
                    <Amount value={section.total} className="app-figure__value" />
                  </div>
                  <div className="app-accounts__grid">
                    {section.groups.map((group) => (
                      <AccountCard
                        key={group.account.id}
                        group={group}
                        selectedId={selected?.id}
                        onOpen={open}
                      />
                    ))}
                  </div>
                </section>
              ))}
              {data.closed.length > 0 && (
                <ClosedAccounts
                  accounts={data.closed}
                  byId={byId}
                  selectedId={selected?.id}
                  onOpen={(id) => open({ type: "account", id, tab: "edit" })}
                />
              )}
            </>
          )}
        </div>

        {wide && content && (
          <aside className="ff-card app-split__panel" aria-label={title}>
            <PanelHead title={title} account={selected} parent={parent} />
            {content}
          </aside>
        )}
      </div>

      {!wide && (
        <Sheet open={content !== undefined} onClose={() => setPanel(undefined)} title={title}>
          <PanelHead account={selected} parent={parent} />
          {content}
        </Sheet>
      )}
    </>
  );
}

function PanelHead({
  title,
  account,
  parent,
}: {
  title?: string;
  account?: Account;
  parent?: Account;
}) {
  const context = account
    ? [
        ACCOUNT_KIND_LABEL[account.kind],
        SCOPE_LABEL[account.scope],
        account.parentId !== undefined && "Unterkonto",
        account.annualCostsReserve && "Konto für jährliche Kosten",
        account.closedOn && `geschlossen am ${formatDate(account.closedOn)}`,
      ]
        .filter(Boolean)
        .join(" · ")
    : parent
      ? `Unterkonto von „${parent.name}“`
      : undefined;
  return (
    <div>
      {context && <div className="text-small ff-muted">{context}</div>}
      {title && <h2 className="ff-card__title">{title}</h2>}
    </div>
  );
}

function PanelContent({
  panel,
  account,
  parent,
  accounts,
  onTab,
  onDone,
}: {
  panel: Panel;
  account?: Account;
  parent?: Account;
  accounts: readonly Account[];
  onTab: (tab: Tab) => void;
  onDone: (message?: string) => void;
}) {
  const capture = useCaptureEnabled();
  if (panel.type === "create") {
    return <AccountForm mode="create" parent={parent} onDone={onDone} />;
  }
  // The account vanished (deleted elsewhere, list refetched): nothing to show
  if (!account) return null;

  const subs = accounts.filter((sub) => sub.parentId === account.id);
  const openSubs = subs.filter((sub) => !sub.closedOn);
  // Closed accounts can still be renamed or deleted, but not corrected or closed again; a correction is a booking, so
  // none while capture is off (WP-53)
  const tabs: Tab[] = account.closedOn
    ? ["edit"]
    : capture
      ? ["edit", "correct", "close"]
      : ["edit", "close"];
  const tab = tabs.includes(panel.tab) ? panel.tab : "edit";

  return (
    <>
      {tabs.length > 1 && (
        <Segmented
          label="Aktion"
          options={tabs.map((value) => ({ value, label: TAB_LABEL[value] }))}
          value={tab}
          onChange={onTab}
        />
      )}
      {tab === "edit" && (
        <AccountForm mode="edit" account={account} hasSubs={subs.length > 0} onDone={onDone} />
      )}
      {tab === "correct" && <CorrectionForm account={account} onDone={onDone} />}
      {tab === "close" && <CloseForm account={account} subs={openSubs} onDone={onDone} />}
    </>
  );
}

function AccountCard({
  group,
  selectedId,
  onOpen,
}: {
  group: AccountGroup;
  selectedId?: number;
  onOpen: (panel: Panel) => void;
}) {
  const { account, subs } = group;
  const capture = useCaptureEnabled();
  const selected = selectedId === account.id || subs.some((sub) => sub.id === selectedId);
  const meta =
    account.kind === "brokerage"
      ? "Eingezahlt, nicht der Kurswert"
      : subs.length > 0
        ? "Gesamtsaldo mit Unterkonten"
        : `Stand ${formatDate(todayIso())}`;
  const action = (tab: Tab) => () => onOpen({ type: "account", id: account.id, tab });

  return (
    <article className={`ff-card app-account${selected ? " is-selected" : ""}`}>
      <div className="ff-card__head">
        <h3 className="ff-card__title">{account.name}</h3>
        <Tag>{ACCOUNT_KIND_LABEL[account.kind]}</Tag>
      </div>
      <div className="ff-card__meta">{meta}</div>
      <div className="ff-balance">
        <Amount value={cardBalance(group)} />
      </div>
      {subs.length > 0 && (
        <ul className="ff-subaccounts">
          <li>
            <span>{account.name} selbst</span>
            <Amount value={cents(account.balance)} />
          </li>
          {subs.map((sub) => (
            <li key={sub.id}>
              <button
                type="button"
                className="app-subaccount"
                aria-current={sub.id === selectedId ? "true" : undefined}
                onClick={() => onOpen({ type: "account", id: sub.id, tab: "edit" })}
              >
                <span>{sub.name}</span>
                <span className="app-visually-hidden">
                  {" "}
                  ({ACCOUNT_KIND_LABEL[sub.kind]}) bearbeiten
                </span>
              </button>
              <Amount value={cents(sub.balance)} />
            </li>
          ))}
        </ul>
      )}
      <div className="app-account__actions">
        <Button variant="ghost" onClick={action("edit")} aria-label={`${account.name} bearbeiten`}>
          Bearbeiten
        </Button>
        {capture && (
          <Button
            variant="ghost"
            onClick={action("correct")}
            aria-label={`Saldo von ${account.name} korrigieren`}
          >
            Saldo korrigieren
          </Button>
        )}
        {account.parentId === undefined && (
          <Button
            variant="ghost"
            onClick={() => onOpen({ type: "create", parentId: account.id })}
            aria-label={`Unterkonto für ${account.name} anlegen`}
          >
            Unterkonto anlegen
          </Button>
        )}
        <Button variant="ghost" onClick={action("close")} aria-label={`${account.name} schließen`}>
          Schließen
        </Button>
      </div>
    </article>
  );
}

function ClosedAccounts({
  accounts,
  byId,
  selectedId,
  onOpen,
}: {
  accounts: readonly Account[];
  byId: ReadonlyMap<number, Account>;
  selectedId?: number;
  onOpen: (id: number) => void;
}) {
  const name = (account: Account) => {
    const parent = account.parentId === undefined ? undefined : byId.get(account.parentId);
    return parent ? `${parent.name} › ${account.name}` : account.name;
  };
  return (
    <details className="ff-card app-closed">
      <summary className="text-heading app-closed__summary">
        Geschlossene Konten ({accounts.length})
      </summary>
      <ul className="app-closed__list">
        {accounts.map((account) => (
          <li key={account.id}>
            <button
              type="button"
              className="app-closed__row"
              aria-current={account.id === selectedId ? "true" : undefined}
              onClick={() => onOpen(account.id)}
            >
              <span className="app-closed__name">{name(account)}</span>
              <span className="text-small ff-muted">
                {SCOPE_LABEL[account.scope]} · geschlossen am {formatDate(account.closedOn ?? "")}
              </span>
            </button>
            <Amount value={cents(account.balance)} />
          </li>
        ))}
      </ul>
      <p className="text-small ff-muted app-hint">
        Geschlossene Konten fehlen in der Erfassung, ihre Buchungen zählen in allen Auswertungen
        weiter.
      </p>
    </details>
  );
}
