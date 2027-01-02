import { type ReactNode, useMemo, useState } from "react";
import { Link, useLocation, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts, useCategories } from "../../api/queries";
import type {
  Account,
  OverviewItem,
  StandingOrderOverview,
  StandingOrderSummary,
  TransferRecommendation,
} from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  Button,
  ButtonLink,
  Card,
  EmptyState,
  ErrorState,
  Field,
  Icon,
  KindBadge,
  Legend,
  LoadingState,
  Meter,
  PageHeader,
  Segmented,
  Select,
  Sheet,
  Tag,
} from "../../components";
import { formatAmount, formatDate, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { readLocal, writeLocal } from "../../lib/storage";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { type CategoryInfo, categoryIndex } from "../bookings/model";
import { useFinancings } from "../financing/api";
import { PaymentButton } from "../financing/PaymentButton";
import { OccurrenceButton } from "./OccurrenceButton";
import { CreateOrderForm } from "./OrderForm";
import { useAllOrders, useOrders, useOverview } from "./api";
import {
  BUCKET_HINT,
  BUCKET_LABEL,
  type Bucket,
  INTERVAL_LABEL,
  type ListRow,
  type OrderGroup,
  type OrderSort,
  SORT_OPTIONS,
  STATUS_LABEL,
  type YearMonth,
  dayMonth,
  formatShare,
  groupOrders,
  isEmptyMonth,
  listRows,
  monthOf,
  monthParam,
  monthTitle,
  bucketOf,
  monthDue,
  monthlyAmount,
  monthYear,
  orderTotals,
  overviewAccounts,
  paidFromLabel,
  parseMonthParam,
  parseSort,
  perYear,
  scheduleText,
  sortOrders,
  splitOrders,
  summary,
} from "./model";
import { OrderName, RecommendationTag, CategoryOrTarget, MonthStepper } from "./parts";
import { PlannedTransfers } from "../financing/MonthTransfers";
import { PlanningOnlyNotice } from "../../app/CaptureNotice";
import { useCaptureEnabled } from "../../app/systemInfo";

const ACCOUNT_KEY = "ff.standingOrders.accountId";
const SORT_KEY = "ff.standingOrders.sort";

type View = "month" | "all";

/** Messages handed over by the detail page after a delete (router state). */
type PageState = { status?: string } | null;

/**
 * Standing orders (WP-40, FR-OV-1/2, ADR-0009): the monthly overview of one top-level account (Netto − Kosten −
 * Überträge = Frei verfügbar), the list of all orders of every account incl. ended ones with whether each is due this
 * month, and "Dauerauftrag anlegen" in a side panel (sheet below 1200px). Account, month and view live in the URL
 * (`?ansicht=monat&konto=1&monat=2026-11`); "Alle" is the default and ignores account and month. It is split into
 * expenses, income and transfers, sorted by name or amount (`?sortierung=betrag-ab`, remembered per device).
 */
export function StandingOrdersPage() {
  const accounts = useAccounts();
  const categories = useCategories();
  const [params, setParams] = useSearchParams();
  const location = useLocation();
  const [creating, setCreating] = useState<number>();
  const [status, setStatus] = useState<string | undefined>(
    () => (location.state as PageState)?.status,
  );
  const [failure, setFailure] = useState<string>();
  const wide = useMediaQuery("(min-width: 1200px)");

  const choices = overviewAccounts(accounts.data ?? []);
  const requested = Number(params.get("konto") ?? readLocal(ACCOUNT_KEY));
  // Without a choice: the first checking account (where salary and rent usually are), else the first account
  const account =
    choices.find((choice) => choice.id === requested) ??
    choices.find((choice) => choice.kind === "checking") ??
    choices[0];
  const month = parseMonthParam(params.get("monat")) ?? monthOf(todayIso());
  // "Alle" is the default; the month view is `?ansicht=monat`
  const view: View = params.get("ansicht") === "monat" ? "month" : "all";

  const sort = parseSort(params.get("sortierung") ?? readLocal(SORT_KEY));

  const overview = useOverview(view === "month" ? account?.id : undefined, month);
  const accountOrders = useOrders(view === "month" ? account?.id : undefined);
  const allOrders = useAllOrders(view === "all");
  const financings = useFinancings(view === "all");
  const orders = view === "all" ? allOrders : accountOrders;
  const index = useMemo(
    () => (categories.data ? categoryIndex(categories.data) : new Map<number, CategoryInfo>()),
    [categories.data],
  );

  const update = (patch: {
    konto?: number;
    monat?: YearMonth;
    ansicht?: View;
    sortierung?: OrderSort;
  }) => {
    const next = new URLSearchParams(params);
    if (patch.konto !== undefined) {
      next.set("konto", String(patch.konto));
      writeLocal(ACCOUNT_KEY, String(patch.konto));
    }
    if (patch.monat) next.set("monat", monthParam(patch.monat));
    if (patch.ansicht) {
      if (patch.ansicht === "month") next.set("ansicht", "monat");
      else next.delete("ansicht");
    }
    if (patch.sortierung) {
      next.set("sortierung", patch.sortierung);
      writeLocal(SORT_KEY, patch.sortierung);
    }
    setParams(next, { replace: true });
  };
  const report = {
    onDone: (message: string) => {
      setFailure(undefined);
      setStatus(message);
    },
    onError: (message: string) => {
      setStatus(undefined);
      setFailure(message);
    },
  };
  const openCreate = () => {
    setStatus(undefined);
    setFailure(undefined);
    setCreating((n) => (n ?? 0) + 1);
  };

  const form = creating !== undefined && (
    <CreateOrderForm
      key={creating}
      accountId={account?.id}
      onDone={(created) => {
        setCreating(undefined);
        if (created) report.onDone(`Dauerauftrag „${created.name}“ angelegt.`);
      }}
    />
  );

  const header = (
    <PageHeader
      title="Daueraufträge"
      context={
        view === "month"
          ? "Plan aus den Daueraufträgen · wird bei jedem Aufruf berechnet"
          : "Alle Aufträge aller Konten, auch beendete"
      }
      actions={
        <>
          {view === "month" && choices.length > 0 && account && (
            <Field label="Konto" className="app-so-account">
              {(control) => (
                <Select
                  {...control}
                  value={account.id}
                  onChange={(event) => update({ konto: Number(event.target.value) })}
                >
                  {choices.map((choice) => (
                    <option key={choice.id} value={choice.id}>
                      {choice.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          )}
          <Segmented
            label="Ansicht"
            className="app-so-view"
            options={[
              { value: "all", label: "Alle" },
              { value: "month", label: "Monat" },
            ]}
            value={view}
            onChange={(value) => update({ ansicht: value })}
          />
          {view === "month" && (
            <MonthStepper month={month} onChange={(m) => update({ monat: m })} />
          )}
          <Button variant="primary" onClick={openCreate}>
            Dauerauftrag anlegen
          </Button>
        </>
      }
    />
  );

  let body: ReactNode;
  if (accounts.isPending) {
    body = <LoadingState />;
  } else if (accounts.isError) {
    body = <ErrorState title="Konten nicht geladen">{errorMessage(accounts.error)}</ErrorState>;
  } else if (!account) {
    body = (
      <EmptyState
        title="Noch keine Konten."
        action={<ButtonLink to={ROUTES.accounts}>Zu den Konten</ButtonLink>}
      >
        Daueraufträge buchen immer auf ein Konto.
      </EmptyState>
    );
  } else if (
    orders.isError ||
    (view === "month" && overview.isError) ||
    (view === "all" && financings.isError)
  ) {
    body = (
      <ErrorState title="Daueraufträge nicht geladen">
        {errorMessage(orders.error ?? overview.error ?? financings.error)}
      </ErrorState>
    );
  } else if (
    !orders.data ||
    (view === "month" && !overview.data) ||
    (view === "all" && !financings.data)
  ) {
    body = <LoadingState />;
  } else if (
    orders.data.length === 0 &&
    (view === "month" || financings.data?.length === 0) &&
    // financing payments (WP-42) show up in the month even without any standing order
    (view === "all" || !overview.data?.costs.items.some((item) => item.financingId !== undefined))
  ) {
    body = (
      <EmptyState
        title="Noch keine Daueraufträge"
        action={
          <Button variant="primary" onClick={openCreate}>
            Dauerauftrag anlegen
          </Button>
        }
      >
        {view === "all"
          ? "Es gibt noch keine wiederkehrenden Einnahmen, Ausgaben oder Überträge."
          : `Für „${account.name}“ gibt es noch keine wiederkehrenden Einnahmen, Ausgaben oder Überträge.`}
      </EmptyState>
    );
  } else {
    body = (
      <>
        <BookingErrors orders={orders.data} />
        {view === "month" && overview.data ? (
          <MonthView
            month={month}
            overview={overview.data}
            orders={orders.data}
            accounts={accounts.data}
            index={index}
            report={report}
          />
        ) : (
          <AllOrders
            rows={listRows(orders.data, financings.data ?? [])}
            accounts={accounts.data}
            index={index}
            sort={sort}
            onSort={(value) => update({ sortierung: value })}
          />
        )}
      </>
    );
  }

  return (
    <>
      {header}
      <PlanningOnlyNotice />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}
      {failure && (
        <div className="app-alert" role="alert">
          {failure}
        </div>
      )}
      <div className="app-split">
        <div className="app-split__main app-so">{body}</div>
        {wide && form && (
          <aside
            className="ff-card app-split__panel app-so-panel"
            aria-label="Dauerauftrag anlegen"
          >
            <h2 className="ff-card__title">Dauerauftrag anlegen</h2>
            {form}
          </aside>
        )}
      </div>
      {!wide && (
        <Sheet
          open={creating !== undefined}
          onClose={() => setCreating(undefined)}
          title="Dauerauftrag anlegen"
        >
          {form}
        </Sheet>
      )}
    </>
  );
}

/** Orders whose last booking failed a ledger rule (ADR-0009 §3), with the server's message and a link. */
function BookingErrors({ orders }: { orders: readonly StandingOrderSummary[] }) {
  const failed = orders.filter((order) => order.bookingError);
  if (failed.length === 0) return null;
  return (
    <div className="app-so-error" role="alert">
      <p className="text-body-strong app-hint">
        {failed.length === 1
          ? "1 Dauerauftrag konnte nicht buchen"
          : `${failed.length} Daueraufträge konnten nicht buchen`}
      </p>
      <ul className="app-so-error__list">
        {failed.map((order) => (
          <li key={order.id} className="text-small">
            <Link to={`${ROUTES.standingOrders}/${order.id}`}>{order.name}</Link>:{" "}
            {order.bookingError}
          </li>
        ))}
      </ul>
      <p className="text-small ff-muted app-hint">
        Nach dem Beheben wird beim nächsten Lauf neu versucht.
      </p>
    </div>
  );
}

type Report = { onDone: (message: string) => void; onError: (message: string) => void };

type SectionKey = "income" | "costs" | "transfers";

const SECTIONS: readonly { key: SectionKey; title: string; target: string }[] = [
  { key: "income", title: "Einnahmen", target: "Kategorie" },
  { key: "costs", title: "Kosten", target: "Kategorie" },
  { key: "transfers", title: "Überträge", target: "Ziel" },
];

const SECTION_EMPTY: Record<SectionKey, string> = {
  income: "Keine Einnahmen in diesem Monat.",
  costs: "Keine Kosten in diesem Monat.",
  transfers: "Keine Überträge in diesem Monat.",
};

/** The section total as in the design: income `+`, costs `−`, transfers `−` in their color. */
function SectionTotal({ section, value }: { section: SectionKey; value: number }) {
  if (section === "income") return <Amount value={cents(value)} kind="income" />;
  if (section === "costs") return <Amount value={cents(value)} kind="expense" />;
  return (
    <span className="ff-amount ff-amount--transfer">{formatAmount(cents(-value), "neutral")}</span>
  );
}

function MonthView({
  month,
  overview,
  orders,
  accounts,
  index,
  report,
}: {
  month: YearMonth;
  overview: StandingOrderOverview;
  orders: readonly StandingOrderSummary[];
  accounts: readonly Account[];
  index: ReadonlyMap<number, CategoryInfo>;
  report: Report;
}) {
  const [selected, setSelected] = useState<string>();
  const item = selected
    ? SECTIONS.flatMap(({ key }) => overview[key].items).find(
        (candidate) => itemKey(candidate) === selected,
      )
    : undefined;
  const close = () => setSelected(undefined);
  const sheetReport = {
    onDone: (message: string) => {
      close();
      report.onDone(message);
    },
    onError: (message: string) => {
      close();
      report.onError(message);
    },
  };
  const empty = isEmptyMonth(overview);

  return (
    <>
      <PlannedTransfers month={month} accountId={overview.accountId} accounts={accounts} />
      <SummaryCard overview={overview} />
      <div className="app-split">
        <div className="app-split__main app-so-sections">
          {empty ? (
            <EmptyState title={`Keine Ausführungen im ${monthTitle(month)}.`}>
              Vierteljährliche, halbjährliche und jährliche Aufträge erscheinen nur in den Monaten,
              in denen sie fällig sind.
            </EmptyState>
          ) : (
            SECTIONS.map(({ key, title, target }) => (
              <section key={key} className="app-so-section" aria-label={title}>
                <div className="app-so-section__head">
                  <h2 className="text-heading app-hint">{title}</h2>
                  <SectionTotal section={key} value={overview[key].total} />
                </div>
                {overview[key].items.length === 0 ? (
                  <p className="text-small ff-muted app-hint">{SECTION_EMPTY[key]}</p>
                ) : (
                  <>
                    <ItemTable
                      items={overview[key].items}
                      target={target}
                      index={index}
                      report={report}
                    />
                    <ItemRows
                      items={overview[key].items}
                      onSelect={(row) => setSelected(itemKey(row))}
                    />
                  </>
                )}
              </section>
            ))
          )}
        </div>
        {(overview.recommendations.length > 0 || overview.plannedChanges.length > 0) && (
          <aside className="app-split__aside" aria-label="Empfehlungen und geplante Änderungen">
            {overview.recommendations.map((recommendation) => (
              <RecommendationCard
                key={recommendation.account.id}
                recommendation={recommendation}
                overviewAccountId={overview.accountId}
                balance={accounts.find((a) => a.id === recommendation.account.id)?.balance}
              />
            ))}
            {overview.plannedChanges.length > 0 && (
              <PlannedChanges overview={overview} orders={orders} />
            )}
          </aside>
        )}
      </div>
      <Sheet
        open={item !== undefined}
        onClose={close}
        title={item ? `Ausführung ${item.name}, ${dayMonth(item.dueDate)}` : "Ausführung"}
      >
        {item && <ItemSheet item={item} report={sheetReport} />}
      </Sheet>
    </>
  );
}

function SummaryCard({ overview }: { overview: StandingOrderOverview }) {
  const sum = summary(overview);
  const shares = sum.shares;
  return (
    <section className="ff-card app-so-summary" aria-label="Zusammenfassung">
      <dl className="app-so-summary__grid">
        <div>
          <dt className="text-label ff-muted">Netto</dt>
          <dd className="ff-balance">
            <Amount value={sum.income} kind="income" />
          </dd>
        </div>
        <div>
          <dt className="text-label ff-muted">− Kosten</dt>
          <dd className="ff-balance">
            <Amount value={sum.costs} kind="expense" />
          </dd>
        </div>
        <div>
          <dt className="text-label ff-muted">− Überträge</dt>
          <dd className="ff-balance">
            <span className="ff-amount ff-amount--transfer">
              {formatAmount(cents(-sum.transfers), "neutral")}
            </span>
          </dd>
        </div>
        <div className="app-so-summary__result">
          <dt className="text-label ff-muted">= Frei verfügbar</dt>
          <dd className="ff-balance">
            <Amount value={sum.left} />
          </dd>
        </div>
      </dl>
      <Meter
        label={
          shares
            ? `Netto aufgeteilt: ${formatShare(shares.costs)} Kosten, ${formatShare(shares.transfers)} Überträge, ${formatShare(shares.left)} frei verfügbar`
            : "Keine Einnahmen in diesem Monat"
        }
        parts={
          sum.income > 0
            ? [
                { label: "Kosten", value: sum.costs, color: "var(--expense)" },
                { label: "Überträge", value: sum.transfers, color: "var(--transfer)" },
                { label: "Frei", value: Math.max(0, sum.left), color: "var(--surface-sunken)" },
              ]
            : []
        }
      />
      {shares && (
        <Legend
          items={[
            { label: `Kosten ${formatShare(shares.costs)}`, color: "var(--expense)" },
            { label: `Überträge ${formatShare(shares.transfers)}`, color: "var(--transfer)" },
            {
              label: `Frei verfügbar ${formatShare(shares.left)}`,
              color: "var(--surface-sunken)",
            },
          ]}
        />
      )}
    </section>
  );
}

function StatusCell({ item }: { item: OverviewItem }) {
  if (item.status === "skipped") return <Tag>{STATUS_LABEL.skipped}</Tag>;
  if (item.status === "planned")
    return <span className="text-body-strong">{STATUS_LABEL.planned}</span>;
  return <span className="ff-muted">{STATUS_LABEL[item.status]}</span>;
}

function ItemAmount({ item }: { item: OverviewItem }) {
  const skipped = item.status === "skipped";
  return (
    <>
      <Amount
        value={cents(item.amount)}
        kind={item.kind}
        className={skipped ? "app-so-struck" : undefined}
      />
      {skipped && <span className="app-visually-hidden"> (zählt nicht)</span>}
    </>
  );
}

/** Name cell: link to the order, upcoming amount change, recommendation tag and booking error. */
function ItemName({ item }: { item: OverviewItem }) {
  return (
    <div className="app-so-name">
      {item.financingId !== undefined ? (
        <>
          <Link
            to={`${ROUTES.financings}/${item.financingId}`}
            className={`text-body-strong app-so-order-link${item.status === "skipped" ? " ff-muted" : ""}`}
          >
            {item.name}
          </Link>{" "}
          <span className="ff-tag app-origin-tag">
            <Icon name="financing" />
            {item.balloon ? "Schlussrate" : "Finanzierung"}
          </span>
        </>
      ) : (
        <OrderName id={item.standingOrderId!} name={item.name} muted={item.status === "skipped"} />
      )}
      {item.nextAmountChange && (
        <div className="text-small ff-muted">
          ab {formatDate(item.nextAmountChange.validFrom)}:{" "}
          {formatAmount(cents(item.nextAmountChange.amount), "transfer")}
        </div>
      )}
      {item.recommendedAmount !== undefined && <RecommendationTag value={item.recommendedAmount} />}
      {item.bookingError && (
        <div className="app-so-row-error">
          <span className="ff-tag app-so-error-tag">Fehler</span>
          <span className="text-small">{item.bookingError}</span>
        </div>
      )}
    </div>
  );
}

/** From 900px: one table per section (design "Main"). */
function ItemTable({
  items,
  target,
  index,
  report,
}: {
  items: readonly OverviewItem[];
  target: string;
  index: ReadonlyMap<number, CategoryInfo>;
  report: Report;
}) {
  return (
    <div className="ff-table-wrap app-only-wide">
      <table className="ff-table">
        <thead>
          <tr>
            <th className="app-so-col-day">Tag</th>
            <th>Bezeichnung</th>
            <th>{target}</th>
            <th>Intervall</th>
            <th>Status</th>
            <th className="num">Betrag</th>
            <th className="app-so-col-action">
              <span className="app-visually-hidden">Aktion</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {items.map((item) => (
            <tr key={itemKey(item)}>
              <td>{dayMonth(item.dueDate)}</td>
              <td>
                <ItemName item={item} />
              </td>
              <td>
                <CategoryOrTarget
                  category={item.category}
                  toAccount={item.toAccount}
                  index={index}
                />
              </td>
              <td>{INTERVAL_LABEL[item.interval]}</td>
              <td>
                <StatusCell item={item} />
              </td>
              <td className="num">
                <ItemAmount item={item} />
              </td>
              <td>
                <ItemAction item={item} report={report} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** Below 900px: stacked rows; a tap opens the sheet with the actions (design "Mobile"). */
function ItemRows({
  items,
  onSelect,
}: {
  items: readonly OverviewItem[];
  onSelect: (item: OverviewItem) => void;
}) {
  return (
    <ul className="ff-rows app-only-narrow app-rows">
      {items.map((item) => {
        const meta = [
          dayMonth(item.dueDate),
          item.toAccount ? `→ ${item.toAccount.name}` : INTERVAL_LABEL[item.interval],
          STATUS_LABEL[item.status],
          item.nextAmountChange &&
            `ab ${dayMonth(item.nextAmountChange.validFrom)}: ${formatAmount(cents(item.nextAmountChange.amount), "transfer")}`,
          item.recommendedAmount !== undefined &&
            `Empfehlung ${formatAmount(cents(item.recommendedAmount), "transfer")}`,
          item.bookingError && "Fehler beim Buchen",
        ]
          .filter(Boolean)
          .join(" · ");
        return (
          <li key={itemKey(item)}>
            <button type="button" className="ff-row app-row-tap" onClick={() => onSelect(item)}>
              <span className={`ff-row__main${item.status === "skipped" ? " ff-muted" : ""}`}>
                {item.name}
              </span>
              <ItemAmount item={item} />
              <span className={`ff-row__meta${item.bookingError ? " app-so-danger" : ""}`}>
                {meta}
              </span>
            </button>
          </li>
        );
      })}
    </ul>
  );
}

/** Identifies an overview row: a standing-order occurrence or a financing payment (WP-42). */
function itemKey(item: OverviewItem): string {
  return item.financingId !== undefined
    ? `f${item.financingId}-${item.dueDate}-${item.paymentKind}`
    : `o${item.standingOrderId}-${item.dueDate}`;
}

/** Aussetzen / Rückgängig for a row: the financing endpoints for a financing payment, else the order's. */
function ItemAction({
  item,
  report,
  look,
}: {
  item: OverviewItem;
  report: Report;
  look?: "row" | "block";
}) {
  if (item.financingId !== undefined) {
    return (
      <PaymentButton
        financingId={item.financingId}
        name={item.name}
        dueDate={item.dueDate}
        kind={item.paymentKind ?? "installment"}
        status={item.status}
        look={look}
        {...report}
      />
    );
  }
  return (
    <OccurrenceButton
      orderId={item.standingOrderId!}
      name={item.name}
      dueDate={item.dueDate}
      status={item.status}
      look={look}
      skipLabel={look === "block" ? "Diesen Monat aussetzen" : undefined}
      {...report}
    />
  );
}

function ItemSheet({ item, report }: { item: OverviewItem; report: Report }) {
  const capture = useCaptureEnabled();
  return (
    <div className="app-form">
      <p className="app-hint">
        {formatDate(item.dueDate)} · {STATUS_LABEL[item.status]} ·{" "}
        <Amount value={cents(item.amount)} kind={item.kind} />
      </p>
      {item.bookingError && (
        <div className="app-alert" role="alert">
          {item.bookingError}
        </div>
      )}
      {item.status === "not_booked" && (
        <p className="text-small ff-muted app-hint">
          {capture
            ? "Liegt vor dem Anlegen des Auftrags und wird nicht gebucht."
            : "Wird nicht gebucht: Die Erfassung ist aus, die Buchung kommt aus Money Manager."}
        </p>
      )}
      <ItemAction item={item} report={report} look="block" />
      {item.financingId !== undefined ? (
        <ButtonLink variant="ghost" block to={`${ROUTES.financings}/${item.financingId}`}>
          Finanzierung öffnen
        </ButtonLink>
      ) : (
        <ButtonLink variant="ghost" block to={`${ROUTES.standingOrders}/${item.standingOrderId}`}>
          Dauerauftrag öffnen
        </ButtonLink>
      )}
    </div>
  );
}

/**
 * Side card for the annual-costs account (WP-55): actual vs. recommended transfer (display only) and the non-monthly
 * expense orders it covers, with the account they're debited from if that isn't the overview's account.
 */
function RecommendationCard({
  recommendation,
  overviewAccountId,
  balance,
}: {
  recommendation: TransferRecommendation;
  overviewAccountId: number;
  balance?: number;
}) {
  return (
    <Card
      title={recommendation.account.name}
      meta={balance !== undefined && `Saldo ${formatAmount(cents(balance), "neutral")}`}
      className="app-so-reco-card"
    >
      <dl className="app-split-list app-so-reco-card__figures">
        <dt>Übertrag pro Monat</dt>
        <dd>
          <Amount value={cents(recommendation.actualMonthly)} className="app-so-strong" />
        </dd>
        <dt className="ff-muted">Empfehlung (Summe ÷ 12)</dt>
        <dd>
          <span className="app-so-reco">
            <Amount value={cents(recommendation.recommendedMonthly)} />
          </span>
        </dd>
      </dl>
      <h3 className="text-label ff-muted app-so-reco-card__label">Zahlt daraus</h3>
      <ul className="ff-subaccounts app-so-reco-card__list">
        {recommendation.paidFrom.map((item) => (
          <li key={item.standingOrderId}>
            <span>
              <span>{paidFromLabel(item)}</span>
              {item.account.id !== overviewAccountId && (
                <span className="ff-muted"> · von {item.account.name}</span>
              )}
            </span>
            <span className="ff-amount">
              {item.interval === "yearly"
                ? formatAmount(cents(item.amount), "transfer")
                : `${perYear(item.interval)} × ${formatAmount(cents(item.amount), "transfer")}`}
            </span>
          </li>
        ))}
      </ul>
      <div className="app-so-reco-card__total">
        <span>Summe pro Jahr</span>
        <Amount value={cents(recommendation.yearlyTotal)} />
      </div>
      <p className="text-small ff-muted app-hint">
        Die Empfehlung ist nur ein Hinweis und zählt in keiner Summe.
      </p>
    </Card>
  );
}

function PlannedChanges({
  overview,
  orders,
}: {
  overview: StandingOrderOverview;
  orders: readonly StandingOrderSummary[];
}) {
  const kinds = new Map(orders.map((order) => [order.id, order.kind]));
  return (
    <Card title="Geplante Änderungen">
      <ul className="app-so-changes">
        {overview.plannedChanges.map((change) => (
          <li key={`${change.standingOrderId}-${change.validFrom}`}>
            <OrderName id={change.standingOrderId} name={change.name} />
            <Amount value={cents(change.amount)} kind={kinds.get(change.standingOrderId)} />
            <span className="text-small ff-muted">
              ab {formatDate(change.validFrom)}, bisher{" "}
              {formatAmount(cents(change.previousAmount), "transfer")}
            </span>
          </li>
        ))}
      </ul>
    </Card>
  );
}

// --- all orders ------------------------------------------------------------------------------------------------------

/**
 * Income, expenses, transfers put aside and what's left, over all running orders and financings, as a monthly average
 * and per year (see `orderTotals`).
 */
function TotalsCard({
  rows,
  accounts,
}: {
  rows: readonly ListRow[];
  accounts: readonly Account[];
}) {
  const totals = orderTotals(rows, accounts);
  const yearly = (value: number) => (
    <dd className="text-small ff-muted">{formatAmount(cents(value), "neutral")} pro Jahr</dd>
  );
  return (
    <section className="ff-card app-so-summary" aria-label="Zusammenfassung">
      <dl className="app-so-summary__grid">
        <div>
          <dt className="text-label ff-muted">Einnahmen Ø / Monat</dt>
          <dd className="ff-balance">
            <Amount value={totals.income.monthly} kind="income" />
          </dd>
          {yearly(totals.income.yearly)}
        </div>
        <div>
          <dt className="text-label ff-muted">− Ausgaben Ø / Monat</dt>
          <dd className="ff-balance">
            <Amount value={totals.expenses.monthly} kind="expense" />
          </dd>
          {yearly(totals.expenses.yearly)}
        </div>
        <div>
          <dt className="text-label ff-muted">− Überträge Ø / Monat</dt>
          <dd className="ff-balance">
            <span className="ff-amount ff-amount--transfer">
              {formatAmount(cents(-totals.transfers.monthly), "neutral")}
            </span>
          </dd>
          {yearly(totals.transfers.yearly)}
        </div>
        <div className="app-so-summary__result">
          <dt className="text-label ff-muted">= Übrig Ø / Monat</dt>
          <dd className="ff-balance">
            <Amount value={totals.left.monthly} />
          </dd>
          {yearly(totals.left.yearly)}
        </div>
      </dl>
      <p className="text-small ff-muted app-hint">
        Laufende Daueraufträge und Finanzierungsraten aller Konten mit dem aktuellen Betrag;
        vierteljährliche und jährliche zählen anteilig. Überträge zählen, wenn sie von einem Giro-
        oder Bargeldkonto auf ein Spar- oder Depotkonto gehen, außer auf das Konto für jährliche
        Kosten: Diese Kosten stecken schon anteilig in den Ausgaben.
        {totals.spending.monthly > 0 &&
          ` Überträge auf Giro- und Bargeldkonten (${formatAmount(totals.spending.monthly, "neutral")} pro Monat) bleiben zum Ausgeben und sind in „Übrig“ enthalten.`}
      </p>
      <BucketLegend />
      <Breakdown rows={rows} accounts={accounts} totals={totals} />
    </section>
  );
}

const BREAKDOWN: readonly { bucket: Bucket; title: string }[] = [
  { bucket: "income", title: "Einnahmen" },
  { bucket: "expenses", title: "Ausgaben" },
  { bucket: "transfers", title: "Überträge, abgezogen (auf Spar- und Depotkonten)" },
  {
    bucket: "spending",
    title: "Überträge zum Ausgeben, nicht abgezogen (auf Giro- und Bargeldkonten)",
  },
  { bucket: "reserve", title: "Jährliche Kosten, nicht abgezogen (stecken schon in den Ausgaben)" },
  { bucket: "fromSavings", title: "Überträge von Spar- und Depotkonten, zählen nicht" },
];

/** Every running row by bucket with its share per month, so each number of the card can be checked by hand. */
function Breakdown({
  rows,
  accounts,
  totals,
}: {
  rows: readonly ListRow[];
  accounts: readonly Account[];
  totals: ReturnType<typeof orderTotals>;
}) {
  const money = (value: number) => formatAmount(cents(value), "neutral");
  return (
    <details className="app-so-breakdown">
      <summary className="text-body-strong app-closed__summary">Aufschlüsselung</summary>
      {BREAKDOWN.map(({ bucket, title }) => {
        const items = rows.filter((row) => bucketOf(row, accounts) === bucket);
        if (items.length === 0) return null;
        const label = `${title}: ${money(totals[bucket].monthly)} pro Monat`;
        return (
          <div key={bucket} className="app-so-breakdown__group">
            <h3 className="text-label ff-muted">
              {title} · Ø {money(totals[bucket].monthly)} / Monat
            </h3>
            <ul aria-label={label} className="app-so-breakdown__list">
              {items.map((row) => (
                <li key={rowKey(row)}>
                  <span>
                    <Link to={rowLink(row)}>{row.name}</Link>
                    <span className="text-small ff-muted">
                      {" "}
                      · {row.account.name}
                      {row.toAccount && ` → ${row.toAccount.name}`} · {perYear(row.interval)} ×{" "}
                      {money(row.currentAmount)} im Jahr
                    </span>
                  </span>
                  <span className="ff-amount">Ø {money(monthlyAmount(row))}</span>
                </li>
              ))}
            </ul>
          </div>
        );
      })}
      <p className="text-small app-hint">
        Übrig: {money(totals.income.monthly)} − {money(totals.expenses.monthly)} −{" "}
        {money(totals.transfers.monthly)} = {money(totals.left.monthly)}
      </p>
    </details>
  );
}

/** The "Zählt als" tag; hovering it shows what it means. */
function BucketTag({ bucket }: { bucket: Bucket }) {
  return (
    <span className="ff-tag app-so-bucket" title={BUCKET_HINT[bucket]}>
      {BUCKET_LABEL[bucket]}
    </span>
  );
}

/** Every "Zählt als" tag with its meaning (the tooltip doesn't work on a phone). */
function BucketLegend() {
  return (
    <details className="app-so-breakdown">
      <summary className="text-body-strong app-closed__summary">Legende</summary>
      <dl className="app-so-legend">
        {(Object.keys(BUCKET_LABEL) as Bucket[]).map((bucket) => (
          <div key={bucket}>
            <dt>
              <BucketTag bucket={bucket} />
            </dt>
            <dd className="text-small">{BUCKET_HINT[bucket]}</dd>
          </div>
        ))}
      </dl>
    </details>
  );
}

/** "zählt als Ausgabe (Ø 4,50 € / Monat)" for the phone rows. */
function bucketText(row: ListRow, accounts: readonly Account[]): string | undefined {
  const bucket = bucketOf(row, accounts);
  if (!bucket) return undefined;
  const share =
    row.interval === "monthly" ? "" : ` (Ø ${formatAmount(monthlyAmount(row), "neutral")} / Monat)`;
  return `zählt als ${BUCKET_LABEL[bucket]}${share}`;
}

/** What the row counts as in the totals, with its monthly share when it isn't monthly anyway. */
function BucketCell({ row, accounts }: { row: ListRow; accounts: readonly Account[] }) {
  const bucket = bucketOf(row, accounts);
  if (!bucket) return null;
  return (
    <>
      <BucketTag bucket={bucket} />
      {row.interval !== "monthly" && (
        <div className="text-small ff-muted">
          Ø {formatAmount(monthlyAmount(row), "neutral")} / Monat
        </div>
      )}
    </>
  );
}

/** "fällig 03.12." or "nein, nächste 10.03.2027" for this month (computed from the schedule, see `monthDue`). */
function dueText(order: ListRow): string {
  const { due, next } = monthDue(order, monthOf(todayIso()));
  if (due) return `fällig ${dayMonth(due)}`;
  return next ? `nein, nächste ${formatDate(next)}` : "nein";
}

/** "ab 30.01.2027: 200,00 €" when a change of the amount is planned; the totals still count the current amount. */
function changeText(order: ListRow): string | undefined {
  const change = order.nextAmountChange;
  return (
    change && `ab ${formatDate(change.validFrom)}: ${formatAmount(cents(change.amount), "neutral")}`
  );
}

function DueCell({ order }: { order: ListRow }) {
  const text = dueText(order);
  return (
    <span className={text.startsWith("fällig") ? "text-body-strong" : "ff-muted"}>{text}</span>
  );
}

/** Link to the order, or to the financing with a "Finanzierung" tag. */
function RowName({ row, muted }: { row: ListRow; muted?: boolean }) {
  if (row.financingId === undefined) return <OrderName id={row.id} name={row.name} muted={muted} />;
  return (
    <>
      <Link
        to={`${ROUTES.financings}/${row.financingId}`}
        className={`text-body-strong app-so-order-link${muted ? " ff-muted" : ""}`}
      >
        {row.name}
      </Link>{" "}
      <span className="ff-tag app-origin-tag">
        <Icon name="financing" />
        Finanzierung
      </span>
    </>
  );
}

const rowKey = (row: ListRow) => (row.financingId !== undefined ? `f${row.id}` : `o${row.id}`);
const rowLink = (row: ListRow) =>
  row.financingId !== undefined
    ? `${ROUTES.financings}/${row.financingId}`
    : `${ROUTES.standingOrders}/${row.id}`;

function OrderTable({
  orders,
  accounts,
  index,
  ended,
}: {
  orders: readonly ListRow[];
  accounts: readonly Account[];
  index: ReadonlyMap<number, CategoryInfo>;
  ended?: boolean;
}) {
  return (
    <div className="ff-table-wrap app-only-wide">
      <table className="ff-table">
        <thead>
          <tr>
            <th>Bezeichnung</th>
            {ended && <th>Art</th>}
            <th>Konto</th>
            <th>Kategorie / Ziel</th>
            <th>Intervall</th>
            <th>{ended ? "Seit" : "Diesen Monat"}</th>
            <th>Ende</th>
            <th className="num">{ended ? "Letzter Betrag" : "Betrag aktuell"}</th>
            {!ended && <th>Zählt als</th>}
          </tr>
        </thead>
        <tbody>
          {orders.map((order) => (
            <tr key={rowKey(order)} className={ended ? "app-so-ended" : undefined}>
              <td>
                <div className="app-so-name">
                  <RowName row={order} muted={ended} />
                  {order.bookingError && (
                    <div className="app-so-row-error">
                      <span className="ff-tag app-so-error-tag">Fehler</span>
                      <span className="text-small">{order.bookingError}</span>
                    </div>
                  )}
                </div>
              </td>
              {ended && (
                <td>
                  <KindBadge kind={order.kind} />
                </td>
              )}
              <td>{order.account.name}</td>
              <td>
                <CategoryOrTarget
                  category={order.category}
                  toAccount={order.toAccount}
                  index={index}
                />
              </td>
              <td>{scheduleText(order.interval, order.anchorDate)}</td>
              <td>{ended ? monthYear(order.anchorDate) : <DueCell order={order} />}</td>
              <td className={order.endDate ? undefined : "ff-muted"}>
                {order.endDate ? formatDate(order.endDate) : "unbefristet"}
              </td>
              <td className="num">
                <Amount value={cents(order.currentAmount)} kind={order.kind} />
                {changeText(order) && (
                  <div className="text-small ff-muted">{changeText(order)}</div>
                )}
              </td>
              {!ended && (
                <td>
                  <BucketCell row={order} accounts={accounts} />
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function OrderRows({
  orders,
  accounts,
  ended,
}: {
  orders: readonly ListRow[];
  accounts: readonly Account[];
  ended?: boolean;
}) {
  return (
    <ul className="ff-rows app-only-narrow app-rows">
      {orders.map((order) => {
        const target = order.toAccount
          ? `${order.account.name} → ${order.toAccount.name}`
          : order.category?.subcategory
            ? `${order.account.name} · ${order.category.main} › ${order.category.subcategory}`
            : [order.account.name, order.category?.main].filter(Boolean).join(" · ");
        const meta = [
          changeText(order),
          scheduleText(order.interval, order.anchorDate),
          target,
          !ended && dueText(order),
          bucketText(order, accounts),
          order.endDate ? `bis ${formatDate(order.endDate)}` : "unbefristet",
          order.bookingError && "Fehler beim Buchen",
        ]
          .filter(Boolean)
          .join(" · ");
        return (
          <li key={rowKey(order)}>
            <Link to={rowLink(order)} className="ff-row app-row-tap app-so-link-row">
              <span className="ff-row__main">
                {order.name}
                {order.financingId !== undefined && " · Finanzierung"}
              </span>
              <Amount value={cents(order.currentAmount)} kind={order.kind} />
              <span className={`ff-row__meta${order.bookingError ? " app-so-danger" : ""}`}>
                {meta}
              </span>
            </Link>
          </li>
        );
      })}
    </ul>
  );
}

/**
 * Monthly average of a group. The transfers' sum covers all of them, while the summary only takes off those that put
 * money aside, so that part is named when it differs.
 */
function GroupTotal({ group, accounts }: { group: OrderGroup; accounts: readonly Account[] }) {
  const total = cents(group.rows.reduce((sum, row) => sum + monthlyAmount(row), 0));
  const deducted = orderTotals(group.rows, accounts).transfers.monthly;
  return (
    <span className="app-so-group-total">
      <span>
        <Amount value={total} kind={group.kind} />
        <span className="text-small ff-muted"> / Monat</span>
      </span>
      {group.kind === "transfer" && deducted !== total && (
        <span className="text-small ff-muted">
          davon {formatAmount(deducted, "neutral")} von „Übrig“ abgezogen
        </span>
      )}
    </span>
  );
}

function AllOrders({
  rows,
  accounts,
  index,
  sort,
  onSort,
}: {
  rows: readonly ListRow[];
  accounts: readonly Account[];
  index: ReadonlyMap<number, CategoryInfo>;
  sort: OrderSort;
  onSort: (sort: OrderSort) => void;
}) {
  const { active, ended } = splitOrders(sortOrders(rows, sort));
  return (
    <>
      {active.length > 0 && <TotalsCard rows={rows} accounts={accounts} />}
      <Field label="Sortieren nach" className="app-so-sort">
        {(control) => (
          <Select
            {...control}
            value={sort}
            onChange={(event) => onSort(parseSort(event.target.value))}
          >
            {SORT_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {active.length === 0 ? (
        <EmptyState title="Keine laufenden Daueraufträge.">
          Die beendeten stehen darunter.
        </EmptyState>
      ) : (
        groupOrders(active).map((group) => (
          <section
            key={group.kind}
            className="app-so-section app-so-section--orders"
            aria-label={group.title}
          >
            <div className="app-so-section__head">
              <h2 className="text-heading app-hint">
                {group.title} ({group.rows.length})
              </h2>
              <GroupTotal group={group} accounts={accounts} />
            </div>
            <OrderTable orders={group.rows} accounts={accounts} index={index} />
            <OrderRows orders={group.rows} accounts={accounts} />
          </section>
        ))
      )}
      {ended.length > 0 && (
        <details className="ff-card app-closed">
          <summary className="text-heading app-closed__summary">Beendet ({ended.length})</summary>
          <div className="app-so-ended-list">
            <OrderTable orders={ended} accounts={accounts} index={index} ended />
            <OrderRows orders={ended} accounts={accounts} ended />
          </div>
        </details>
      )}
    </>
  );
}
