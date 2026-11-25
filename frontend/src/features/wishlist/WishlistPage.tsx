import { useState } from "react";
import { useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useCategories } from "../../api/queries";
import {
  Amount,
  Button,
  EmptyState,
  ErrorState,
  Icon,
  Input,
  LoadingState,
  PageHeader,
  Segmented,
  Select,
  Sheet,
} from "../../components";
import { formatAmount, formatDate, monthName, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { BuyForm, DropForm, SettingsFormView, WishFormView } from "./WishForms";
import {
  type ListView,
  type SortKey,
  type WishItem,
  type WishPriority,
  type WishStatus,
  type WishSummary,
  HIGHLIGHT_LABEL,
  PRIORITIES,
  PRIORITY_LABEL,
  SORT_LABEL,
  STATUS_LABEL,
  categoryLabel,
  countFor,
  isFiltered,
  parseView,
  priceDiff,
  visibleItems,
  wishCount,
  writeView,
} from "./model";
import { useWishAction, useWishList, useWishlistSettings } from "./useWishlist";

type Panel = { type: "create" } | { type: "edit"; item: WishItem };
type Dialog = { type: "buy" | "drop"; item: WishItem } | { type: "settings" };

const STATUSES: readonly WishStatus[] = ["open", "bought", "dropped"];
const SORTS: readonly SortKey[] = ["priority", "age", "price", "name"];

type Actions = {
  onBuy: (item: WishItem) => void;
  onDrop: (item: WishItem) => void;
  onEdit: (item: WishItem) => void;
  onReopen: (item: WishItem) => void;
  onDelete: (item: WishItem) => void;
};

/**
 * Wishlist (WP-48, FR-WL-1…3): open wishes with age and highlight, bought and dropped ones as history. Tab, sort,
 * priority filter and search live in the URL. The open wishes count as planned spending of the current month.
 */
export function WishlistPage() {
  const [params, setParams] = useSearchParams();
  const view = parseView(params);
  const list = useWishList(view.status);
  const categories = useCategories();
  const action = useWishAction();
  const [panel, setPanel] = useState<Panel>();
  const [dialog, setDialog] = useState<Dialog>();
  const [status, setStatus] = useState<string>();
  const table = useMediaQuery("(min-width: 900px)");
  const wide = useMediaQuery("(min-width: 1200px)");
  const today = todayIso();

  const update = (patch: Partial<ListView>) =>
    setParams(writeView(params, { ...view, ...patch }), { replace: true });
  const done = (message?: string) => {
    setPanel(undefined);
    setDialog(undefined);
    if (message) setStatus(message);
  };
  const report = (message: string) => setStatus(message);

  const actions: Actions = {
    onBuy: (item) => setDialog({ type: "buy", item }),
    onDrop: (item) => setDialog({ type: "drop", item }),
    onEdit: (item) => {
      setStatus(undefined);
      setPanel({ type: "edit", item });
    },
    onReopen: (item) =>
      action.mutate(
        { type: "reopen", id: item.id },
        {
          onSuccess: () => report(`„${item.name}“ ist wieder offen.`),
          onError: (failure) => report(errorMessage(failure)),
        },
      ),
    onDelete: (item) => {
      if (
        !window.confirm(
          `„${item.name}“ löschen? Der Wunsch verschwindet auch aus dem Verlauf. Das lässt sich nicht rückgängig machen.`,
        )
      ) {
        return;
      }
      action.mutate(
        { type: "delete", id: item.id },
        {
          onSuccess: () => report(`„${item.name}“ gelöscht.`),
          onError: (failure) => report(errorMessage(failure)),
        },
      );
    },
  };

  const add = () => {
    setStatus(undefined);
    setPanel({ type: "create" });
  };
  const panelTitle = panel?.type === "edit" ? panel.item.name : "Wunsch hinzufügen";
  const form = panel && (
    <WishFormView
      key={panel.type === "edit" ? panel.item.id : "new"}
      item={panel.type === "edit" ? panel.item : undefined}
      today={today}
      onDone={done}
    />
  );

  const summary = list.data?.summary;
  const items = list.data ? visibleItems(list.data.items, view) : [];

  return (
    <>
      <PageHeader
        title="Wunschliste"
        context={summary ? `${wishCount(summary.openCount)} offen` : undefined}
        actions={
          <>
            <Button
              variant="ghost"
              aria-label="Einstellungen der Wunschliste"
              onClick={() => setDialog({ type: "settings" })}
            >
              <Icon name="settings" />
            </Button>
            <Button variant="primary" onClick={add}>
              Wunsch hinzufügen
            </Button>
          </>
        }
      />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}

      <div className="app-split">
        <div className="app-split__main app-wishlist">
          {list.isPending ? (
            <LoadingState />
          ) : list.isError ? (
            <ErrorState title="Wunschliste nicht geladen">{errorMessage(list.error)}</ErrorState>
          ) : (
            <>
              <Summary
                summary={summary!}
                category={categoryLabel(categories.data, summary!.plannedCategoryId)}
                onSettings={() => setDialog({ type: "settings" })}
              />
              <Segmented
                label="Status"
                className="app-wishlist__tabs"
                options={STATUSES.map((value) => ({
                  value,
                  label: `${STATUS_LABEL[value]} (${countFor(summary!, value)})`,
                }))}
                value={view.status}
                onChange={(value) => update({ status: value })}
              />
              <StatusSummary status={view.status} summary={summary!} />
              <Filters view={view} onChange={update} />
              {list.data.items.length === 0 ? (
                <EmptyState
                  title="Keine Wünsche"
                  action={
                    view.status === "open" && (
                      <Button variant="primary" onClick={add}>
                        Wunsch hinzufügen
                      </Button>
                    )
                  }
                >
                  {view.status === "open"
                    ? "Was du kaufen möchtest, kommt hierher: mit Preis, Grund und Priorität."
                    : `Noch nichts ${STATUS_LABEL[view.status].toLowerCase()}.`}
                </EmptyState>
              ) : items.length === 0 ? (
                <EmptyState
                  title="Kein Wunsch passt"
                  action={
                    <Button onClick={() => update({ priority: undefined, query: "" })}>
                      Filter zurücksetzen
                    </Button>
                  }
                />
              ) : table ? (
                <WishTable status={view.status} items={items} actions={actions} />
              ) : (
                <WishCards items={items} actions={actions} />
              )}
            </>
          )}
        </div>
        {wide && form && (
          <aside className="ff-card app-split__panel" aria-label={panelTitle}>
            <h2 className="ff-card__title">{panelTitle}</h2>
            {form}
          </aside>
        )}
      </div>

      {!wide && (
        <Sheet open={form !== undefined} onClose={() => setPanel(undefined)} title={panelTitle}>
          {form}
        </Sheet>
      )}
      <Sheet
        open={dialog !== undefined}
        onClose={() => setDialog(undefined)}
        title={
          dialog?.type === "buy"
            ? `„${dialog.item.name}“ gekauft`
            : dialog?.type === "drop"
              ? `„${dialog.item.name}“ verwerfen`
              : "Einstellungen der Wunschliste"
        }
      >
        {dialog?.type === "buy" ? (
          <BuyForm key={dialog.item.id} item={dialog.item} today={today} onDone={done} />
        ) : dialog?.type === "drop" ? (
          <DropForm key={dialog.item.id} item={dialog.item} today={today} onDone={done} />
        ) : dialog?.type === "settings" ? (
          <Settings onDone={done} />
        ) : null}
      </Sheet>
    </>
  );
}

function Settings({ onDone }: { onDone: (message?: string) => void }) {
  const settings = useWishlistSettings();
  const categories = useCategories();
  if (settings.isError || categories.isError) {
    return (
      <ErrorState title="Einstellungen nicht geladen">
        {errorMessage(settings.error ?? categories.error)}
      </ErrorState>
    );
  }
  if (!settings.data || !categories.data) return <LoadingState />;
  return <SettingsFormView settings={settings.data} trees={categories.data} onDone={onDone} />;
}

// --- summary ---------------------------------------------------------------------------------------------------------

function Summary({
  summary,
  category,
  onSettings,
}: {
  summary: WishSummary;
  category?: string;
  onSettings: () => void;
}) {
  const month = monthName(new Date().getMonth() + 1);
  return (
    <section className="ff-card app-wish-summary" aria-label="Zusammenfassung">
      <div className="app-wish-summary__main">
        <div className="text-body-strong">
          Offen: {wishCount(summary.openCount)} · {formatAmount(cents(summary.openListTotal))}
        </div>
        {category ? (
          <div className="text-small ff-muted">
            davon in Ausgaben eingerechnet:{" "}
            <span className="app-planned">{formatAmount(cents(summary.plannedExpense))}</span> unter{" "}
            {category}, {month}
          </div>
        ) : (
          <div className="text-small app-wish-summary__hint">
            Kategorie für geplante Ausgaben fehlt: die offenen Wünsche erscheinen nicht in den
            Ausgaben.{" "}
            <button type="button" className="app-link-button" onClick={onSettings}>
              Einstellungen öffnen
            </button>
          </div>
        )}
      </div>
      <dl className="app-wish-summary__prio">
        {PRIORITIES.map((priority) => (
          <div key={priority}>
            <dt className="text-small ff-muted">{PRIORITY_LABEL[priority]}</dt>
            <dd>
              <Amount value={cents(summary.perPriority[priority])} />
            </dd>
          </div>
        ))}
      </dl>
    </section>
  );
}

/** Year summary under "Gekauft", the not-spent total under "Verworfen". */
function StatusSummary({ status, summary }: { status: WishStatus; summary: WishSummary }) {
  if (status === "bought" && summary.boughtYears.length > 0) {
    return (
      <ul className="app-wish-years text-small ff-muted">
        {summary.boughtYears.map((year) => (
          <li key={year.year}>
            {year.year}: {year.count === 1 ? "1 Kauf" : `${year.count} Käufe`} ·{" "}
            {formatAmount(cents(year.paidTotal))} · Ø {year.averageDays}{" "}
            {year.averageDays === 1 ? "Tag" : "Tage"} auf der Liste
          </li>
        ))}
      </ul>
    );
  }
  if (status === "dropped" && summary.droppedCount > 0) {
    return (
      <p className="app-wish-years text-small ff-muted">
        {summary.droppedCount === 1 ? "1 Wunsch" : `${summary.droppedCount} Wünsche`} verworfen ·{" "}
        {formatAmount(cents(summary.droppedListTotal))} nicht ausgegeben
      </p>
    );
  }
  return null;
}

function Filters({
  view,
  onChange,
}: {
  view: ListView;
  onChange: (patch: Partial<ListView>) => void;
}) {
  return (
    <div className="app-wish-filters">
      <Input
        type="search"
        aria-label="Suche in Name, Grund und Notiz"
        placeholder="Suchen …"
        value={view.query}
        onChange={(event) => onChange({ query: event.target.value })}
      />
      <Select
        aria-label="Priorität filtern"
        value={view.priority ?? ""}
        onChange={(event) =>
          onChange({ priority: (event.target.value || undefined) as WishPriority | undefined })
        }
      >
        <option value="">Alle Prioritäten</option>
        {PRIORITIES.map((priority) => (
          <option key={priority} value={priority}>
            {PRIORITY_LABEL[priority]}
          </option>
        ))}
      </Select>
      <Select
        aria-label="Sortieren nach"
        value={view.sort}
        onChange={(event) => onChange({ sort: event.target.value as SortKey })}
      >
        {SORTS.map((sort) => (
          <option key={sort} value={sort}>
            Sortieren: {SORT_LABEL[sort]}
          </option>
        ))}
      </Select>
      {isFiltered(view) && (
        <Button variant="ghost" onClick={() => onChange({ priority: undefined, query: "" })}>
          Filter zurücksetzen
        </Button>
      )}
    </div>
  );
}

// --- pieces ------------------------------------------------------------------------------------------------------------

function PriorityBadge({ priority }: { priority: WishPriority }) {
  return <span className={`app-prio app-prio--${priority}`}>{PRIORITY_LABEL[priority]}</span>;
}

function HighlightTag({ item }: { item: WishItem }) {
  if (item.highlight === "none") return null;
  return (
    <span className={`ff-tag${item.highlight === "long" ? " app-tag--warn" : ""}`}>
      {HIGHLIGHT_LABEL[item.highlight]}
    </span>
  );
}

function WishName({ item }: { item: WishItem }) {
  return (
    <>
      <span className="app-wish__name">
        {item.name}
        {item.url && (
          <a
            href={item.url}
            target="_blank"
            rel="noreferrer noopener"
            className="app-wish__link"
            aria-label={`Link zu ${item.name}`}
          >
            <Icon name="link" />
          </a>
        )}
      </span>
      {item.reason && <span className="text-small ff-muted app-wish__reason">{item.reason}</span>}
    </>
  );
}

function ExpenseMark({ item }: { item: WishItem }) {
  return item.excludeFromExpenses ? (
    <span className="app-wish__excluded" title="Nicht in Ausgaben einbezogen">
      <Icon name="excluded" />
      <span className="app-visually-hidden">nicht in Ausgaben</span>
    </span>
  ) : (
    <span className="app-wish__counted" title="In Ausgaben eingerechnet">
      <Icon name="check" />
      <span className="app-visually-hidden">in Ausgaben</span>
    </span>
  );
}

function Diff({ item }: { item: WishItem }) {
  const diff = priceDiff(item);
  if (diff === 0) return null;
  return (
    <span className={`text-small app-diff ${diff < 0 ? "app-diff--less" : "app-diff--more"}`}>
      {formatAmount(diff, "neutral", true)}
    </span>
  );
}

function RowActions({ item, actions }: { item: WishItem; actions: Actions }) {
  const name = item.name;
  return (
    <span className="app-wish__actions">
      {item.status === "open" ? (
        <>
          <Button onClick={() => actions.onBuy(item)} aria-label={`${name}: gekauft`}>
            Gekauft
          </Button>
          <Button
            variant="ghost"
            onClick={() => actions.onDrop(item)}
            aria-label={`${name} verwerfen`}
          >
            Verwerfen
          </Button>
        </>
      ) : (
        <Button
          variant="ghost"
          onClick={() => actions.onReopen(item)}
          aria-label={`${name} wieder öffnen`}
        >
          Wieder öffnen
        </Button>
      )}
      {item.status !== "dropped" && (
        <Button
          variant="ghost"
          onClick={() => actions.onEdit(item)}
          aria-label={`${name} bearbeiten`}
        >
          Bearbeiten
        </Button>
      )}
      <Button variant="ghost" onClick={() => actions.onDelete(item)} aria-label={`${name} löschen`}>
        Löschen
      </Button>
    </span>
  );
}

// --- table (from 900px) ------------------------------------------------------------------------------------------------

function WishTable({
  status,
  items,
  actions,
}: {
  status: WishStatus;
  items: readonly WishItem[];
  actions: Actions;
}) {
  return (
    <div className="ff-table-wrap">
      <table className="ff-table app-wish-table">
        <caption className="app-visually-hidden">Wünsche: {STATUS_LABEL[status]}</caption>
        <thead>
          {status === "open" ? (
            <tr>
              <th scope="col">Name</th>
              <th scope="col">Priorität</th>
              <th scope="col" className="num">
                Preis
              </th>
              <th scope="col" className="num">
                erwartet
              </th>
              <th scope="col">Seit</th>
              <th scope="col">Ausgaben</th>
              <th scope="col">
                <span className="app-visually-hidden">Aktionen</span>
              </th>
            </tr>
          ) : (
            <tr>
              <th scope="col">Name</th>
              <th scope="col" className="num">
                {status === "bought" ? "Preis → bezahlt" : "Preis"}
              </th>
              <th scope="col">{status === "bought" ? "gekauft am" : "verworfen am"}</th>
              <th scope="col">Wartezeit</th>
              {status === "dropped" && <th scope="col">Grund</th>}
              <th scope="col">
                <span className="app-visually-hidden">Aktionen</span>
              </th>
            </tr>
          )}
        </thead>
        <tbody>
          {items.map((item) =>
            status === "open" ? (
              <tr key={item.id}>
                <th scope="row" className="app-th-plain">
                  <WishName item={item} />
                </th>
                <td>
                  <PriorityBadge priority={item.priority} />
                </td>
                <td className="num">
                  <Amount value={cents(item.price)} />
                </td>
                <td className="num">
                  {item.expectedPrice === undefined ? (
                    <span className="ff-muted">—</span>
                  ) : (
                    <Amount value={cents(item.expectedPrice)} />
                  )}
                </td>
                <td>
                  <span className="app-wish__since">
                    {formatDate(item.addedOn)}
                    <span className="text-small ff-muted">{item.ageText}</span>
                    <HighlightTag item={item} />
                  </span>
                </td>
                <td>
                  <ExpenseMark item={item} />
                </td>
                <td>
                  <RowActions item={item} actions={actions} />
                </td>
              </tr>
            ) : (
              <tr key={item.id}>
                <th scope="row" className="app-th-plain">
                  <WishName item={item} />
                </th>
                <td className="num">
                  {status === "bought" ? (
                    <span className="app-wish__paid">
                      <span className="ff-muted">{formatAmount(cents(item.price))} →</span>{" "}
                      <Amount value={cents(item.paidPrice ?? 0)} />
                      <Diff item={item} />
                    </span>
                  ) : (
                    <Amount value={cents(item.price)} />
                  )}
                </td>
                <td>{item.closedOn && formatDate(item.closedOn)}</td>
                <td>{item.ageText}</td>
                {status === "dropped" && (
                  <td>{item.dropReason ?? <span className="ff-muted">—</span>}</td>
                )}
                <td>
                  <RowActions item={item} actions={actions} />
                </td>
              </tr>
            ),
          )}
        </tbody>
      </table>
    </div>
  );
}

// --- cards (phone) -----------------------------------------------------------------------------------------------------

function WishCards({ items, actions }: { items: readonly WishItem[]; actions: Actions }) {
  return (
    <ul className="app-wish-cards" aria-label="Wünsche">
      {items.map((item) => (
        <li key={item.id} className="ff-card app-wish-card">
          <div className="app-wish-card__head">
            <div className="app-wish-card__title">
              <WishName item={item} />
            </div>
            {item.status === "open" && <PriorityBadge priority={item.priority} />}
          </div>
          <div className="app-wish-card__meta">
            {item.status === "bought" ? (
              <span className="app-wish__paid">
                <span className="ff-muted">{formatAmount(cents(item.price))} →</span>{" "}
                <Amount value={cents(item.paidPrice ?? 0)} />
                <Diff item={item} />
              </span>
            ) : (
              <Amount value={cents(item.countedPrice)} />
            )}
            <span className="text-small ff-muted">
              {item.status === "open"
                ? `seit ${item.ageText}`
                : `${item.closedOn ? formatDate(item.closedOn) : ""} · ${item.ageText} gewartet`}
            </span>
            <HighlightTag item={item} />
            {item.status === "open" && <ExpenseMark item={item} />}
          </div>
          {item.status === "dropped" && item.dropReason && (
            <p className="text-small ff-muted app-card-text">{item.dropReason}</p>
          )}
          <div className="app-wish-card__actions">
            {item.status === "open" ? (
              <Button
                variant="primary"
                onClick={() => actions.onBuy(item)}
                aria-label={`${item.name}: gekauft`}
              >
                Gekauft
              </Button>
            ) : (
              <Button
                onClick={() => actions.onReopen(item)}
                aria-label={`${item.name} wieder öffnen`}
              >
                Wieder öffnen
              </Button>
            )}
            <CardMenu item={item} actions={actions} />
          </div>
        </li>
      ))}
    </ul>
  );
}

/** The secondary actions of a card in a small disclosure menu. */
function CardMenu({ item, actions }: { item: WishItem; actions: Actions }) {
  const [open, setOpen] = useState(false);
  const run = (callback: (item: WishItem) => void) => () => {
    setOpen(false);
    callback(item);
  };
  return (
    <div className="app-menu">
      <Button
        variant="ghost"
        aria-expanded={open}
        aria-label={`Weitere Aktionen für ${item.name}`}
        onClick={() => setOpen((current) => !current)}
      >
        <Icon name="dots" />
      </Button>
      {open && (
        <ul className="ff-card app-menu__list">
          {item.status === "open" && (
            <li>
              <button type="button" onClick={run(actions.onDrop)}>
                Verwerfen
              </button>
            </li>
          )}
          {item.status !== "dropped" && (
            <li>
              <button type="button" onClick={run(actions.onEdit)}>
                Bearbeiten
              </button>
            </li>
          )}
          <li>
            <button type="button" onClick={run(actions.onDelete)}>
              Löschen
            </button>
          </li>
        </ul>
      )}
    </div>
  );
}
