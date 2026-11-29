import type { ReactNode } from "react";
import { useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { Scope } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  ButtonLink,
  Card,
  ErrorState,
  Field,
  Legend,
  LoadingState,
  PageHeader,
  Segmented,
  Select,
  Tag,
} from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { SCOPE_LABEL, SCOPES } from "../accounts/model";
import {
  GROUP_LABEL,
  type View,
  dayMonth,
  monthLabel,
  parseView,
  viewParam,
} from "../projection/model";
import { SCOPE_PARAM, parseScope } from "../reports/model";
import { BalanceChart } from "./BalanceChart";
import {
  type BalanceHistory,
  type BalanceHistoryMonth,
  RANGES,
  type TrendRange,
  balancePickerGroups,
  newestFirst,
  parseRange,
  rangeParam,
  summary,
} from "./model";
import { useBalanceHistory } from "./useBalanceHistory";

/**
 * Kontostände (WP-43, FR-OV-4): the balance of one account, or Gesamtvermögen / Liquide / Depots, at every month end,
 * computed by the server from the bookings on every request. View, scope and range live in the URL.
 */
export function BalanceHistoryPage() {
  const [params, setParams] = useSearchParams();
  const accounts = useAccounts();
  const view = parseView(params.get("ansicht"));
  const range = parseRange(params.get("zeitraum"));
  const selected =
    "account" in view ? accounts.data?.find((a) => a.id === view.account) : undefined;
  // A single account brings its own scope; the sums use the switch
  const scope: Scope = selected?.scope ?? parseScope(params.get("bereich")) ?? "private";
  const history = useBalanceHistory(view, scope, range);

  const update = (patch: { view?: View; scope?: Scope; range?: TrendRange }) => {
    const next = new URLSearchParams(params);
    if (patch.view) next.set("ansicht", viewParam(patch.view));
    if (patch.scope) {
      next.set("bereich", SCOPE_PARAM[patch.scope]);
      if ("account" in view && !patch.view) next.set("ansicht", viewParam({ group: "total" }));
    }
    if (patch.range) next.set("zeitraum", rangeParam(patch.range));
    setParams(next, { replace: true });
  };

  const header = (
    <PageHeader
      title="Kontostände"
      context="Saldo je Monatsende, berechnet aus allen Buchungen"
      actions={
        <>
          <Field label="Ansicht" className="app-prj-view">
            {(control) => (
              <Select
                {...control}
                value={viewParam(view)}
                onChange={(event) => update({ view: parseView(event.target.value) })}
              >
                {balancePickerGroups(accounts.data ?? [], scope).map((group) => (
                  <optgroup key={group.label} label={group.label}>
                    {group.options.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </optgroup>
                ))}
              </Select>
            )}
          </Field>
          <Segmented
            label="Bereich"
            className="app-scope"
            options={SCOPES.map((s) => ({ value: s, label: SCOPE_LABEL[s] }))}
            value={scope}
            onChange={(next) => update({ scope: next })}
          />
          <Segmented
            label="Zeitraum"
            className="app-bal-range"
            options={RANGES}
            value={range}
            onChange={(next) => update({ range: next })}
          />
        </>
      }
    />
  );

  const failed = accounts.error ?? history.error;
  if (failed) {
    return (
      <>
        {header}
        <ErrorState
          title="Kontostände nicht geladen"
          action={
            <ButtonLink to={`${ROUTES.balances}?ansicht=${viewParam({ group: "total" })}`}>
              Zum Gesamtvermögen
            </ButtonLink>
          }
        >
          {errorMessage(failed)}
        </ErrorState>
      </>
    );
  }
  if (!history.data) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }

  const data = history.data;
  const name = data.account?.name ?? GROUP_LABEL[data.group ?? "total"];
  const total = data.group === "total";
  const figures = summary(data);
  if (!figures) {
    return (
      <>
        {header}
        <div className="ff-card app-prj-empty" role="status">
          <p className="text-body-strong app-hint">
            {data.account
              ? "Noch keine Buchungen auf diesem Konto"
              : "Noch keine Buchungen auf diesen Konten"}
          </p>
          <p className="text-small ff-muted app-hint">
            Sobald Buchungen bis heute erfasst sind, steht hier der Saldo je Monatsende.
          </p>
        </div>
      </>
    );
  }

  return (
    <>
      {header}
      <Summary history={data} figures={figures} />
      <Card
        title="Verlauf"
        className="app-bal-chart"
        meta={
          total ? (
            <Legend
              items={[
                { label: "Liquide", color: "var(--accent)" },
                { label: "Depots", color: "var(--transfer)" },
              ]}
            />
          ) : undefined
        }
      >
        <BalanceChart
          history={data}
          label={`${name} je Monatsende: von ${formatAmount(cents(data.openingBalance ?? 0))} am ${formatDate(data.openingDate!)} auf ${formatAmount(cents(figures.balance))}`}
        />
        {figures.lowest.balance < 0 && (
          <p className="text-small app-hint app-prj-negative">
            Der Saldo lag unter 0&nbsp;€: niedrigster Monatsendstand{" "}
            {formatAmount(cents(figures.lowest.balance))} im {monthLabel(figures.lowest.month)}.
          </p>
        )}
        {data.hasMarketValue && (
          <p className="text-small ff-muted app-hint">
            {data.account || data.group === "brokerage" ? "Kurswert" : "Depots mit Kurswert"} laut
            Stichtagen, dazwischen fortgeschrieben (letzter Kurswert + Ein-/Auszahlungen seitdem);
            gestrichelt: gebuchter Saldo.
          </p>
        )}
        {data.withoutMarketValue && (
          <p className="text-small ff-muted app-hint">
            {data.account || data.group === "brokerage"
              ? "Gebuchter Saldo"
              : "Depots mit gebuchtem Saldo"}
            , ohne Kursentwicklung.
          </p>
        )}
        {data.group && data.accounts.some((a) => a.closedOn) && (
          <p className="text-small ff-muted app-hint">
            Geschlossene Konten zählen für die Monate mit, in denen sie Geld hatten.
          </p>
        )}
      </Card>
      <Months history={data} />
    </>
  );
}

// --- pieces -----------------------------------------------------------------------------------------------------------

/** A balance: negative values in the negative color. */
function Balance({ value, strong }: { value: number; strong?: boolean }) {
  const classes = [value < 0 && "app-prj-negative", strong && "app-prj-strong"]
    .filter(Boolean)
    .join(" ");
  return <Amount value={cents(value)} className={classes || undefined} />;
}

/** Inflows (+) or outflows (−) of a month; nothing moving shows a dash. */
function Flow({ value, kind }: { value: number; kind: "income" | "expense" }) {
  if (value === 0) return <span className="ff-muted">–</span>;
  return <Amount value={cents(value)} kind={kind} />;
}

/** A signed change or correction: + in the income color, − in the negative color. */
function Change({ value }: { value: number }) {
  if (value === 0) return <span className="ff-muted">–</span>;
  return (
    <Amount
      value={cents(value)}
      plus
      kind="neutral"
      className={value < 0 ? "app-prj-negative" : "ff-amount--income"}
    />
  );
}

function Figure({ label, children }: { label: string; children: [ReactNode, ReactNode] }) {
  const [value, note] = children;
  return (
    <div className="app-stat-figure">
      <div className="text-label ff-muted">{label}</div>
      <div className="ff-balance">{value}</div>
      <div className="text-small ff-muted">{note}</div>
    </div>
  );
}

function Summary({
  history,
  figures,
}: {
  history: BalanceHistory;
  figures: NonNullable<ReturnType<typeof summary>>;
}) {
  const last = history.months.at(-1)!;
  const total = history.group === "total";
  // WP-49: with valuations the change is the market value's
  const market = history.hasMarketValue;
  const marketNow = last.marketValue ?? figures.balance;
  const marketOpening = history.openingMarketValue ?? history.openingBalance ?? 0;
  return (
    <section className="ff-card app-stat-figures app-bal-summary" aria-label="Zusammenfassung">
      <Figure label={`${last.current ? "HEUTE" : "STAND"} · ${formatDate(last.to)}`}>
        <Balance
          value={history.hasMarketValue ? (last.marketValue ?? figures.balance) : figures.balance}
        />
        {history.hasMarketValue ? (
          <>
            Kurswert · gebucht {formatAmount(cents(figures.balance))}
            {total && <> · Liquide {formatAmount(cents(last.liquid ?? 0))}</>}
          </>
        ) : total ? (
          <>
            Liquide {formatAmount(cents(last.liquid ?? 0))} · Depots{" "}
            {formatAmount(cents(last.brokerage ?? 0))}
          </>
        ) : last.current ? null : (
          <>Konto geschlossen</>
        )}
      </Figure>
      <Figure label={`VERÄNDERUNG SEIT ${formatDate(history.openingDate!)}`}>
        <Change value={market ? marketNow - marketOpening : figures.change} />
        <>
          von {formatAmount(cents(market ? marketOpening : (history.openingBalance ?? 0)))}
          {market && " (Kurswert)"}
        </>
      </Figure>
      <Figure label="HÖCHSTER MONATSENDSTAND">
        <Balance value={figures.highest.balance} />
        <>{monthLabel(figures.highest.month)}</>
      </Figure>
      <Figure label="NIEDRIGSTER MONATSENDSTAND">
        <Balance value={figures.lowest.balance} />
        <>{monthLabel(figures.lowest.month)}</>
      </Figure>
    </section>
  );
}

/** Market value of a month end (WP-49); a carried-forward one says since which valuation. */
function MarketValue({ month }: { month: BalanceHistoryMonth }) {
  if (month.marketValue === undefined) return <span className="ff-muted">–</span>;
  return (
    <>
      <Balance value={month.marketValue} />
      {month.carriedForward && month.valuationDate && (
        <span className="text-small ff-muted app-bal-carried">
          fortgeschrieben seit {dayMonth(month.valuationDate)}
        </span>
      )}
    </>
  );
}

function MonthName({ month }: { month: BalanceHistoryMonth }) {
  return (
    <>
      <span className="text-body-strong">{monthLabel(month)}</span>
      {month.current && (
        <>
          {" "}
          <Tag>laufend</Tag> <span className="text-small ff-muted">bis {dayMonth(month.to)}</span>
        </>
      )}
    </>
  );
}

/** Per month, newest first: a table on wide screens, rows below. */
function Months({ history }: { history: BalanceHistory }) {
  const wide = useMediaQuery("(min-width: 900px)");
  const total = history.group === "total";
  const corrections = history.hasCorrections;
  const market = history.hasMarketValue;
  const rows = newestFirst(history.months);
  const note = [
    history.group
      ? "Eingänge und Ausgänge zählen nur Geld, das die Summe verlässt oder hinzukommt; Überträge zwischen den enthaltenen Konten heben sich auf."
      : "Eingänge und Ausgänge enthalten auch Überträge von und zu anderen Konten.",
    corrections
      ? "Korrekturen sind Saldo-Abgleiche mit dem echten Kontostand."
      : "Keine Korrekturen im Zeitraum, darum keine eigene Spalte.",
    "Der laufende Monat zeigt den Stand von heute; Buchungen mit späterem Datum stehen in der Prognose.",
  ].join(" ");
  return (
    <section className="app-prj-months" aria-label="Monate">
      <h2 className="text-heading app-hint">Monate</h2>
      {wide ? (
        <div className="ff-table-wrap">
          <table className="ff-table" aria-label="Monate">
            <thead>
              <tr>
                <th>Monat</th>
                <th className="num">Eingänge</th>
                <th className="num">Ausgänge</th>
                {corrections && <th className="num">Korrekturen</th>}
                {total && <th className="num">Liquide</th>}
                {total && <th className="num">Depots</th>}
                <th className="num">
                  {market ? "Eingezahlt" : total ? "Gesamt Monatsende" : "Saldo Monatsende"}
                </th>
                {market && <th className="num">Kurswert</th>}
                <th className="num">Veränderung</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((m) => (
                <tr
                  key={`${m.year}-${m.month}`}
                  className={m.endBalance < 0 ? "app-prj-row--negative" : undefined}
                >
                  <td>
                    <MonthName month={m} />
                  </td>
                  <td className="num">
                    <Flow value={m.inflows} kind="income" />
                  </td>
                  <td className="num">
                    <Flow value={-m.outflows} kind="expense" />
                  </td>
                  {corrections && (
                    <td className="num">
                      <Change value={m.corrections} />
                    </td>
                  )}
                  {total && (
                    <td className="num">
                      <Balance value={m.liquid ?? 0} />
                    </td>
                  )}
                  {total && (
                    <td className="num">
                      <Balance value={m.brokerage ?? 0} />
                    </td>
                  )}
                  <td className="num">
                    <Balance value={m.endBalance} strong />
                  </td>
                  {market && (
                    <td className="num">
                      <MarketValue month={m} />
                    </td>
                  )}
                  <td className="num">
                    <Change value={m.change} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="ff-card app-prj-rows">
          <div className="ff-rows__day">
            <span>Monat · Eingänge · Ausgänge{corrections ? " · Korr." : ""}</span>
            <span>Monatsende</span>
          </div>
          <ul className="ff-rows">
            {rows.map((m) => (
              <li key={`${m.year}-${m.month}`} className="ff-row">
                <span className="ff-row__main">
                  <span className="text-body-strong">{monthLabel(m)}</span>
                  {m.current && (
                    <>
                      {" "}
                      <Tag>laufend</Tag>
                    </>
                  )}
                </span>
                <span className="ff-row__meta">
                  {[
                    m.inflows === 0 ? "–" : `+${formatAmount(cents(m.inflows))}`,
                    m.outflows === 0 ? "–" : formatAmount(cents(m.outflows)),
                    ...(corrections && m.corrections !== 0
                      ? [`Korr. ${formatAmount(cents(m.corrections))}`]
                      : []),
                    ...(m.current ? [`bis ${dayMonth(m.to)}`] : []),
                    ...(market && m.marketValue !== undefined
                      ? [`Kurswert ${formatAmount(cents(m.marketValue))}`]
                      : []),
                  ].join(" · ")}
                </span>
                <Balance value={m.endBalance} strong />
              </li>
            ))}
          </ul>
        </div>
      )}
      <p className="text-small ff-muted app-hint">{note}</p>
    </section>
  );
}
