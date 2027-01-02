import type { ReactNode } from "react";
import { Link, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { Scope } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { SCENARIO_LABEL } from "../financing/repaymentPlan";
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
} from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { SCOPE_LABEL, SCOPES } from "../accounts/model";
import { SCOPE_PARAM, parseScope } from "../reports/model";
import {
  GROUP_LABEL,
  HORIZONS,
  type Horizon,
  type Projection,
  type ProjectionMonth,
  type UnbookedOccurrence,
  type View,
  basisLabel,
  dayMonth,
  horizonLabel,
  isFlat,
  monthLabel,
  parseHorizon,
  parseView,
  partBalance,
  pickerGroups,
  viewParam,
} from "./model";
import { ProjectionChart } from "./ProjectionChart";
import { useProjection } from "./useProjection";

const VARIABLE_OFF = "aus";

/**
 * Projection (WP-41, FR-PRJ-1): balance of one account, or Gesamtvermögen / Liquide / Depots, over the coming months:
 * today's balance plus standing orders, future bookings and the variable spending (Ø). Computed by the server on every
 * request; view, scope, horizon and the variable switch live in the URL.
 */
export function ProjectionPage() {
  const [params, setParams] = useSearchParams();
  const accounts = useAccounts();
  const view = parseView(params.get("ansicht"));
  const horizon = parseHorizon(params.get("monate"));
  const variable = params.get("variabel") !== VARIABLE_OFF;
  const selected =
    "account" in view ? accounts.data?.find((a) => a.id === view.account) : undefined;
  // A single account brings its own scope; the sums use the switch
  const scope: Scope = selected?.scope ?? parseScope(params.get("bereich")) ?? "private";
  const projection = useProjection(view, scope, horizon, variable);

  const update = (patch: { view?: View; scope?: Scope; horizon?: Horizon; variable?: boolean }) => {
    const next = new URLSearchParams(params);
    if (patch.view) next.set("ansicht", viewParam(patch.view));
    if (patch.scope) {
      next.set("bereich", SCOPE_PARAM[patch.scope]);
      if ("account" in view && !patch.view) next.set("ansicht", viewParam({ group: "total" }));
    }
    if (patch.horizon) next.set("monate", patch.horizon);
    if (patch.variable !== undefined) {
      if (patch.variable) next.delete("variabel");
      else next.set("variabel", VARIABLE_OFF);
    }
    setParams(next, { replace: true });
  };

  const header = (
    <PageHeader
      title="Prognose"
      context={
        "group" in view
          ? `Summe aller ${scope === "private" ? "privaten" : "geschäftlichen"} Konten · Überträge zwischen ihnen heben sich auf`
          : "Saldo heute + Daueraufträge + erfasste Zukunftsbuchungen − Ø variable Ausgaben · wird bei jedem Aufruf berechnet"
      }
      actions={
        <>
          <Field label="Ansicht" className="app-prj-view">
            {(control) => (
              <Select
                {...control}
                value={viewParam(view)}
                onChange={(event) => update({ view: parseView(event.target.value) })}
              >
                {pickerGroups(accounts.data ?? [], scope).map((group) => (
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
            className="app-prj-horizon"
            options={HORIZONS}
            value={horizon}
            onChange={(next) => update({ horizon: next })}
          />
        </>
      }
    />
  );

  const failed = accounts.error ?? projection.error;
  if (failed) {
    return (
      <>
        {header}
        <ErrorState
          title="Prognose nicht geladen"
          action={
            <ButtonLink to={`${ROUTES.projection}?ansicht=${viewParam({ group: "total" })}`}>
              Zum Gesamtvermögen
            </ButtonLink>
          }
        >
          {errorMessage(failed)}
        </ErrorState>
      </>
    );
  }
  if (!projection.data) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }

  const data = projection.data;
  const name = data.account?.name ?? GROUP_LABEL[data.group ?? "total"];
  const total = data.group === "total";
  return (
    <>
      {header}
      <Warnings warnings={data.warnings} />
      {data.plan && (
        <p className="text-small ff-muted app-hint" role="note">
          Rechnet mit deinem aktiven <Link to={ROUTES.repaymentPlan}>Tilgungsplan</Link> („
          {SCENARIO_LABEL[data.plan.scenario]}“) statt mit den Daueraufträgen, die er ersetzt.
        </p>
      )}
      {data.planFailed && (
        <div className="app-alert" role="alert">
          Dein <Link to={ROUTES.repaymentPlan}>Tilgungsplan</Link> lässt sich nicht mehr berechnen.
          Die Prognose zeigt deshalb nur die Daueraufträge.
        </div>
      )}
      <Summary
        projection={data}
        onVariable={(on) => update({ variable: on })}
        variableSwitch={variable}
      />
      {isFlat(data) && (
        <div className="ff-card app-prj-empty" role="status">
          <p className="text-body-strong app-hint">
            {data.account
              ? "Keine Daueraufträge für dieses Konto"
              : "Keine Daueraufträge für diese Konten"}
          </p>
          <p className="text-small ff-muted app-hint">
            Ohne Daueraufträge und Zukunftsbuchungen bleibt der Saldo gleich
            {data.variable.included && data.variable.monthly !== 0
              ? ", bis auf die variablen Ausgaben"
              : ""}
            . <Link to={ROUTES.standingOrders}>Daueraufträge anlegen</Link>
          </p>
        </div>
      )}
      <div className="app-prj-layout">
        <Card
          title="Verlauf"
          className="app-prj-chart"
          meta={
            <Legend
              items={
                total
                  ? [
                      { label: "Liquide", color: "var(--accent)" },
                      { label: "Depots", color: "var(--transfer)" },
                    ]
                  : [
                      { label: "Saldo Monatsende", color: "var(--accent)" },
                      { label: "Tiefststand im Monat", color: "var(--ink-muted)" },
                    ]
              }
            />
          }
        >
          <ProjectionChart
            projection={data}
            label={`${name}: ${formatAmount(cents(data.startBalance))} heute, ${formatAmount(cents(data.endBalance))} am ${formatDate(data.endDate)}; Tiefststand ${formatAmount(cents(data.lowest.balance))} am ${formatDate(data.lowest.date)}`}
          />
          {data.lowest.balance < 0 && (
            <p className="text-small app-hint app-prj-negative">
              Der Saldo fällt unter 0&nbsp;€: Tiefststand {formatAmount(cents(data.lowest.balance))}{" "}
              am {formatDate(data.lowest.date)}.
            </p>
          )}
          <AssumptionHint projection={data} />
          {data.startMarketValueAsOf ? (
            <p className="text-small ff-muted app-hint">
              Start: Kurswert {formatDate(data.startMarketValueAsOf).slice(0, 6)} fortgeschrieben,
              ohne Kursentwicklung.
            </p>
          ) : (
            (data.onlyBrokerage ||
              (data.group && data.accounts.some((a) => a.kind === "brokerage"))) && (
              <p className="text-small ff-muted app-hint">
                {data.onlyBrokerage ? "Gebuchter Saldo" : "Depots mit gebuchtem Saldo"}, ohne
                Kursentwicklung.
              </p>
            )
          )}
        </Card>
        {data.group && <Accounts projection={data} horizon={horizon} />}
      </div>
      <Months projection={data} />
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

/** Due dates up to today that weren't booked (ADR-0009 §3): not counted, with the order's message and a link. */
function Warnings({ warnings }: { warnings: readonly UnbookedOccurrence[] }) {
  if (warnings.length === 0) return null;
  return (
    <div className="app-so-error" role="alert">
      <p className="text-body-strong app-hint">
        {warnings.length === 1
          ? "1 Ausführung nicht gebucht, nicht eingerechnet"
          : `${warnings.length} Ausführungen nicht gebucht, nicht eingerechnet`}
      </p>
      <ul className="app-so-error__list">
        {warnings.map((w) => (
          <li key={`${w.standingOrderId}-${w.dueDate}`} className="text-small">
            <Link to={`${ROUTES.standingOrders}/${w.standingOrderId}`}>{w.name}</Link>,{" "}
            {formatDate(w.dueDate)}, {formatAmount(cents(w.amount))}
            {w.message ? `: ${w.message}` : ": noch nicht gebucht."}
          </li>
        ))}
      </ul>
    </div>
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
  projection,
  variableSwitch,
  onVariable,
}: {
  projection: Projection;
  variableSwitch: boolean;
  onVariable: (on: boolean) => void;
}) {
  const total = projection.group === "total";
  const change = projection.endBalance - projection.startBalance;
  const parts = (at: "start" | "end") =>
    total && (
      <>
        Liquide {formatAmount(cents(partBalance(projection, "liquid", at)))} · Depots{" "}
        {formatAmount(cents(partBalance(projection, "brokerage", at)))}
      </>
    );
  const v = projection.variable;
  const flatRate = v.accounts.some((a) => a.account.id === projection.plan?.mainAccountId);
  return (
    <section className="ff-card app-stat-figures app-prj-summary" aria-label="Zusammenfassung">
      <Figure label={`HEUTE · ${formatDate(projection.startDate)}`}>
        <Balance value={projection.startBalance} />
        {parts("start") || null}
      </Figure>
      <Figure
        label={`${horizonLabel(projection.horizon).toUpperCase()} · ${formatDate(projection.endDate)}`}
      >
        <Balance value={projection.endBalance} />
        <>
          <Amount
            value={cents(change)}
            plus
            kind="neutral"
            className={
              change < 0 ? "app-prj-negative" : change > 0 ? "ff-amount--income" : undefined
            }
          />
          {total && <> · {parts("end")}</>}
        </>
      </Figure>
      <Figure label="TIEFSTSTAND">
        <Balance value={projection.lowest.balance} />
        <>am {formatDate(projection.lowest.date)}</>
      </Figure>
      <div className="app-prj-variable">
        <label className="app-prj-variable__switch">
          <input
            type="checkbox"
            checked={variableSwitch}
            onChange={(event) => onVariable(event.target.checked)}
          />
          <span className="text-body-strong">Variable Ausgaben (Ø) einrechnen</span>
        </label>
        <div className="app-prj-variable__amount">
          <Amount value={cents(v.monthly)} plus /> / Monat
        </div>
        <div className="text-small ff-muted">
          {flatRate && v.accounts.length === 1
            ? "Pauschale aus dem Tilgungsplan"
            : v.months === 0 || !v.basisFrom || !v.basisTo
              ? "Noch keine Buchungen ohne Dauerauftrag in den letzten 6 vollen Monaten."
              : v.monthly === 0
                ? `Keine Buchungen ohne Dauerauftrag in ${basisLabel(v.basisFrom, v.basisTo)}`
                : projection.group && v.accounts.length > 1
                  ? v.accounts
                      .map(
                        (a) =>
                          `${a.account.name} ${formatAmount(cents(a.monthly))}${a.account.id === projection.plan?.mainAccountId ? " (Pauschale)" : ""}`,
                      )
                      .join(" · ")
                  : `Ø ${basisLabel(v.basisFrom, v.basisTo)}${v.months < 6 ? ` (${v.months} ${v.months === 1 ? "Monat" : "Monate"})` : ""}, Buchungen ohne Dauerauftrag`}
        </div>
      </div>
    </section>
  );
}

/** The accounts of a sum, each with its own projection (start → end), linking to it. */
function Accounts({ projection, horizon }: { projection: Projection; horizon: Horizon }) {
  return (
    <aside className="ff-card app-prj-accounts" aria-label="Enthaltene Konten">
      <div className="ff-card__head">
        <h2 className="ff-card__title">Enthaltene Konten</h2>
        <span className="ff-card__meta">heute → {formatDate(projection.endDate)}</span>
      </div>
      {projection.accounts.length === 0 ? (
        <p className="text-small ff-muted app-hint">Keine offenen Konten in dieser Summe.</p>
      ) : (
        <ul className="ff-subaccounts app-prj-accounts__list">
          {projection.accounts.map((a) => (
            <li key={a.account.id}>
              <Link
                to={`${ROUTES.projection}?ansicht=${viewParam({ account: a.account.id })}&monate=${horizon}`}
              >
                {a.parentId !== undefined ? `↳ ${a.account.name}` : a.account.name}
              </Link>
              <span className="ff-amount">
                {formatAmount(cents(a.startBalance))} → {formatAmount(cents(a.endBalance))}
              </span>
            </li>
          ))}
        </ul>
      )}
    </aside>
  );
}

function MonthName({ month, first }: { month: ProjectionMonth; first: boolean }) {
  return (
    <>
      <span className="text-body-strong">{monthLabel(month)}</span>
      {first && month.from.slice(8) !== "01" && (
        <span className="text-small ff-muted"> ab {dayMonth(month.from)}</span>
      )}
      {month.assumed && (
        <span className="ff-tag app-assumed-tag" title="Mit angenommenem Anschlusszins">
          Annahme
        </span>
      )}
    </>
  );
}

/** Financing payments under an assumed follow-up rate (WP-42): "ab MM/JJJJ mit angenommenem Anschlusszins". */
function AssumptionHint({ projection }: { projection: Projection }) {
  const first = projection.months.find((m) => m.assumed);
  if (!first) return null;
  return (
    <p className="text-small ff-muted app-hint" role="note">
      ab {String(first.month).padStart(2, "0")}/{first.year} mit angenommenem Anschlusszins (
      <Link to={ROUTES.financings}>Finanzierungen</Link>)
    </p>
  );
}

/** Per month: inflows, outflows, end balance and the lowest balance with its date. A table on wide screens, rows below. */
function Months({ projection }: { projection: Projection }) {
  const wide = useMediaQuery("(min-width: 900px)");
  const total = projection.group === "total";
  const note = projection.group
    ? "Eingänge und Ausgänge zählen nur Geld, das die Summe verlässt oder hinzukommt. Überträge zwischen den enthaltenen Konten tauchen hier nicht auf."
    : "Ausgänge enthalten Daueraufträge, Überträge auf andere Konten und die variablen Ausgaben (Ø, gleichmäßig auf die Tage verteilt).";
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
                {total && <th className="num">Liquide</th>}
                {total && <th className="num">Depots</th>}
                <th className="num">{total ? "Gesamt Monatsende" : "Saldo Monatsende"}</th>
                <th className="num">Tiefststand</th>
              </tr>
            </thead>
            <tbody>
              {projection.months.map((m, index) => (
                <tr
                  key={`${m.year}-${m.month}`}
                  className={m.lowestBalance < 0 ? "app-prj-row--negative" : undefined}
                >
                  <td>
                    <MonthName month={m} first={index === 0} />
                  </td>
                  <td className="num">
                    <Flow value={m.inflows} kind="income" />
                  </td>
                  <td className="num">
                    <Flow value={-m.outflows} kind="expense" />
                  </td>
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
                  <td className="num">
                    <Balance value={m.lowestBalance} />{" "}
                    <span className="text-small ff-muted">{dayMonth(m.lowestDate)}</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="ff-card app-prj-rows">
          <div className="ff-rows__day">
            <span>Monat · Tiefststand</span>
            <span>Monatsende</span>
          </div>
          <ul className="ff-rows">
            {projection.months.map((m, index) => (
              <li key={`${m.year}-${m.month}`} className="ff-row">
                <span className="ff-row__main">
                  <MonthName month={m} first={index === 0} />
                </span>
                <span className={`ff-row__meta${m.lowestBalance < 0 ? " app-prj-negative" : ""}`}>
                  tief {formatAmount(cents(m.lowestBalance))} am {dayMonth(m.lowestDate)}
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
