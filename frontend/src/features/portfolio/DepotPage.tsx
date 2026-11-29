import { type ReactNode, useState } from "react";
import { useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { Scope } from "../../api/types";
import {
  Amount,
  Button,
  Card,
  EmptyState,
  ErrorState,
  Field,
  Icon,
  LoadingState,
  PageHeader,
  Segmented,
  Select,
  Sheet,
  Tag,
} from "../../components";
import { formatAmount, formatDate, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { SCOPE_LABEL, SCOPES } from "../accounts/model";
import { BalanceChart } from "../balances/BalanceChart";
import { RANGES, parseRange, rangeParam } from "../balances/model";
import { useBalanceHistory } from "../balances/useBalanceHistory";
import { SCOPE_PARAM, parseScope } from "../reports/model";
import { PositionsEditor } from "./PositionsEditor";
import { ValuationForm } from "./ValuationForm";
import { useDeleteValuation, usePortfolio, useValuations } from "./api";
import {
  DEPOT_PARAM,
  type HoldingValuation,
  type HoldingValuationLine,
  type PortfolioDepot,
  combine,
  defaultValuationDate,
  formatPrice,
  formatShare,
  formatSignedPermille,
  formatUnits,
  gainClass,
} from "./model";

const TITLE = "Depot";

export const NOTE =
  "Kurswerte von Hand erfasst. Zwischen Stichtagen: letzter Kurswert + Ein-/Auszahlungen seitdem. Gewinn = Kurswert − eingezahlt (inkl. Dividenden auf dem Depotkonto), ohne Steuern.";

type Panel =
  | { type: "valuation"; depot: PortfolioDepot; date: string; editId?: number }
  | { type: "positions"; depot: PortfolioDepot };

/**
 * Depot (WP-49, ADR-0011): market value from hand-entered valuations, gain against the booked balance, positions of
 * the latest valuation and the list of valuations. Depot, scope and range live in the URL.
 */
export function DepotPage() {
  const [params, setParams] = useSearchParams();
  const accounts = useAccounts();
  const scope: Scope = parseScope(params.get("bereich")) ?? "private";
  const portfolio = usePortfolio(scope);
  const [panel, setPanel] = useState<Panel>();
  const [notice, setNotice] = useState<string>();
  const today = todayIso();

  const setParam = (key: string, value: string | null) => {
    const next = new URLSearchParams(params);
    if (value === null) next.delete(key);
    else next.set(key, value);
    if (key === "bereich") next.delete(DEPOT_PARAM);
    setParams(next, { replace: true });
  };

  const hasBusinessDepot = (accounts.data ?? []).some(
    (a) => a.kind === "brokerage" && a.scope === "business",
  );
  const depots = portfolio.data?.depots ?? [];
  const requested = Number(params.get(DEPOT_PARAM));
  const selected = depots.length === 1 ? depots[0] : depots.find((d) => d.account.id === requested);
  const taken = (useValuations(selected?.account.id).data ?? []).map((v) => v.date);

  const header = (
    <PageHeader
      title={TITLE}
      context="Kurswert laut Stichtagen · Gewinn gegenüber dem eingezahlten Betrag"
      actions={
        <>
          {depots.length > 1 && (
            <Field label="Depot" className="app-prj-view">
              {(control) => (
                <Select
                  {...control}
                  value={selected ? String(selected.account.id) : ""}
                  onChange={(event) => setParam(DEPOT_PARAM, event.target.value || null)}
                >
                  <option value="">Alle Depots</option>
                  {depots.map((d) => (
                    <option key={d.account.id} value={String(d.account.id)}>
                      {d.account.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          )}
          {hasBusinessDepot && (
            <Segmented
              label="Bereich"
              className="app-scope"
              options={SCOPES.map((s) => ({ value: s, label: SCOPE_LABEL[s] }))}
              value={scope}
              onChange={(next) => setParam("bereich", SCOPE_PARAM[next])}
            />
          )}
          {selected && !selected.closedOn && (
            <Button
              variant="primary"
              className="app-pf-btn"
              onClick={() =>
                setPanel({
                  type: "valuation",
                  depot: selected,
                  date: defaultValuationDate(today, taken),
                })
              }
            >
              <Icon name="plus" className="app-btn-icon" /> Stichtag erfassen
            </Button>
          )}
        </>
      }
    />
  );

  const failed = portfolio.error ?? accounts.error;
  if (failed) {
    return (
      <>
        {header}
        <ErrorState title="Depot nicht geladen">{errorMessage(failed)}</ErrorState>
      </>
    );
  }
  if (!portfolio.data) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }
  if (depots.length === 0) {
    return (
      <>
        {header}
        <EmptyState title="Kein Depot">
          Lege unter „Konten“ ein Konto der Art Depot an; dann kannst du hier Kurswerte erfassen.
        </EmptyState>
      </>
    );
  }

  const done = (message?: string) => {
    setPanel(undefined);
    if (message) setNotice(message);
  };

  return (
    <>
      {header}
      {notice && (
        <p className="app-pf-notice text-small" role="status">
          {notice}
        </p>
      )}
      {selected ? (
        <DepotDetails
          key={selected.account.id}
          depot={selected}
          scope={scope}
          today={today}
          range={parseRange(params.get("zeitraum"))}
          onRange={(range) => setParam("zeitraum", rangeParam(range))}
          onValuation={(date, editId) =>
            setPanel({ type: "valuation", depot: selected, date, editId })
          }
          onPositions={() => setPanel({ type: "positions", depot: selected })}
          onNotice={setNotice}
        />
      ) : (
        <AllDepots
          depots={depots}
          scope={scope}
          range={parseRange(params.get("zeitraum"))}
          onRange={(range) => setParam("zeitraum", rangeParam(range))}
          onPick={(id) => setParam(DEPOT_PARAM, String(id))}
        />
      )}
      <p className="text-small ff-muted app-hint app-pf-note">{NOTE}</p>
      <Sheet
        open={panel !== undefined}
        onClose={() => setPanel(undefined)}
        variant="side"
        title={
          panel?.type === "positions"
            ? `Positionen · ${panel.depot.account.name}`
            : panel?.type === "valuation" && panel.editId !== undefined
              ? `Stichtag bearbeiten · ${panel.depot.account.name}`
              : `Stichtag erfassen · ${panel?.depot.account.name ?? ""}`
        }
      >
        {panel?.type === "valuation" ? (
          <ValuationForm
            key={`${panel.depot.account.id}-${panel.date}-${panel.editId ?? "new"}`}
            accountId={panel.depot.account.id}
            depotName={panel.depot.account.name}
            today={today}
            initialDate={panel.date}
            editId={panel.editId}
            onDone={done}
          />
        ) : panel?.type === "positions" ? (
          <PositionsEditor
            key={panel.depot.account.id}
            accountId={panel.depot.account.id}
            positions={panel.depot.positions}
            onDone={done}
          />
        ) : null}
      </Sheet>
    </>
  );
}

// --- pieces -----------------------------------------------------------------------------------------------------------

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

/** A gain: income color from 0 on, negative color below. */
function Gain({ gain, permille }: { gain: number; permille?: number }) {
  const tone = gain >= 0 ? "ff-amount--income" : "app-prj-negative";
  return (
    <span className={tone}>
      <Amount value={cents(gain)} plus className={tone} />
      {permille !== undefined && (
        <span className="app-pf-permille"> {formatSignedPermille(permille)}</span>
      )}
    </span>
  );
}

function Head({
  marketValue,
  bookedBalance,
  gain,
  gainPermille,
  asOf,
  valuated,
  carriedForward,
  flows,
}: {
  marketValue: number;
  bookedBalance: number;
  gain: number;
  gainPermille?: number;
  asOf?: string;
  valuated: boolean;
  carriedForward?: boolean;
  flows?: number;
}) {
  return (
    <section className="ff-card app-stat-figures app-pf-head" aria-label="Kurswert">
      <Figure label="KURSWERT">
        <Amount value={cents(marketValue)} className="app-prj-strong" />
        {!valuated ? (
          <>noch kein Stichtag – eingezahlter Betrag</>
        ) : carriedForward && flows !== undefined ? (
          <>
            fortgeschrieben seit {formatDate(asOf!).slice(0, 6)} (
            {formatAmount(cents(flows), "neutral", true)}{" "}
            {flows < 0 ? "Ein-/Auszahlungen" : "Einzahlungen"})
          </>
        ) : (
          <>Stand {formatDate(asOf!)}</>
        )}
      </Figure>
      <Figure label="EINGEZAHLT">
        <Amount value={cents(bookedBalance)} />
        <>gebuchter Saldo heute</>
      </Figure>
      <Figure label="GEWINN">
        <Gain gain={gain} permille={gainPermille} />
        <>{gainPermille === undefined ? "ohne % (nichts eingezahlt)" : "Kurswert − eingezahlt"}</>
      </Figure>
    </section>
  );
}

function History({
  view,
  scope,
  range,
  onRange,
  empty,
}: {
  view: { account: number } | { group: "brokerage" };
  scope: Scope;
  range: ReturnType<typeof parseRange>;
  onRange: (range: ReturnType<typeof parseRange>) => void;
  empty?: ReactNode;
}) {
  const history = useBalanceHistory(view, scope, range);
  return (
    <Card
      title="Verlauf"
      className="app-bal-chart"
      meta={
        <Segmented
          label="Zeitraum"
          className="app-bal-range"
          options={RANGES}
          value={range}
          onChange={onRange}
        />
      }
    >
      {empty ??
        (history.error ? (
          <p className="app-alert">{errorMessage(history.error)}</p>
        ) : !history.data ? (
          <LoadingState />
        ) : history.data.months.length === 0 ? (
          <p className="text-small ff-muted app-hint">Noch keine Buchungen auf diesem Depot.</p>
        ) : (
          <>
            <BalanceChart
              history={history.data}
              label={`Kurswert je Monatsende, gestrichelt der gebuchte Saldo`}
            />
            <p className="text-small ff-muted app-hint">
              Linie: Kurswert je Monatsende · gestrichelt: eingezahlt (gebuchter Saldo)
            </p>
          </>
        ))}
    </Card>
  );
}

function AllDepots({
  depots,
  scope,
  range,
  onRange,
  onPick,
}: {
  depots: readonly PortfolioDepot[];
  scope: Scope;
  range: ReturnType<typeof parseRange>;
  onRange: (range: ReturnType<typeof parseRange>) => void;
  onPick: (id: number) => void;
}) {
  const sum = combine(depots);
  return (
    <div className="app-pf">
      <Head {...sum} />
      <History view={{ group: "brokerage" }} scope={scope} range={range} onRange={onRange} />
      <Card title="Depots">
        <ul className="ff-rows">
          {depots.map((d) => (
            <li key={d.account.id} className="ff-row">
              <span className="ff-row__main">
                <button type="button" className="app-sp-link" onClick={() => onPick(d.account.id)}>
                  {d.account.name}
                </button>
                {d.closedOn && (
                  <>
                    {" "}
                    <Tag>geschlossen</Tag>
                  </>
                )}
              </span>
              <span className="ff-row__meta">
                {d.basis === "valuation" ? `Stand ${formatDate(d.asOf!)}` : "noch kein Stichtag"}
                {" · eingezahlt "}
                {formatAmount(cents(d.bookedBalance))}
                {" · Gewinn "}
                <Gain gain={d.gain} permille={d.gainPermille} />
              </span>
              <Amount value={cents(d.marketValue)} className="app-prj-strong" />
            </li>
          ))}
        </ul>
      </Card>
    </div>
  );
}

function DepotDetails({
  depot,
  scope,
  today,
  range,
  onRange,
  onValuation,
  onPositions,
  onNotice,
}: {
  depot: PortfolioDepot;
  scope: Scope;
  today: string;
  range: ReturnType<typeof parseRange>;
  onRange: (range: ReturnType<typeof parseRange>) => void;
  onValuation: (date: string, editId?: number) => void;
  onPositions: () => void;
  onNotice: (message: string) => void;
}) {
  const valuations = useValuations(depot.account.id);
  const remove = useDeleteValuation();
  const dates = (valuations.data ?? []).map((v) => v.date);
  const first = () => onValuation(defaultValuationDate(today, dates));

  const confirmDelete = (v: HoldingValuation) => {
    if (
      !window.confirm(
        `Stichtag vom ${formatDate(v.date)} (${formatAmount(cents(v.marketValue))}) löschen? Das lässt sich nicht rückgängig machen.`,
      )
    )
      return;
    remove.mutate(v.id, {
      onSuccess: () => onNotice(`Stichtag vom ${formatDate(v.date)} gelöscht.`),
      onError: (failure) => onNotice(errorMessage(failure)),
    });
  };

  return (
    <div className="app-pf">
      <Head
        marketValue={depot.marketValue}
        bookedBalance={depot.bookedBalance}
        gain={depot.gain}
        gainPermille={depot.gainPermille}
        asOf={depot.asOf}
        valuated={depot.basis === "valuation"}
        carriedForward={depot.carriedForward}
        flows={depot.flowsSinceValuation}
      />
      <History
        view={{ account: depot.account.id }}
        scope={scope}
        range={range}
        onRange={onRange}
        empty={
          depot.valuationCount === 0 ? (
            <div className="app-pf-empty" role="status">
              <p className="text-body-strong app-hint">
                Noch kein Stichtag erfasst – der Kurswert ist bis dahin der eingezahlte Betrag
              </p>
              {!depot.closedOn && (
                <Button variant="primary" onClick={first}>
                  Ersten Stichtag erfassen
                </Button>
              )}
            </div>
          ) : undefined
        }
      />
      <Card
        title={depot.latest ? `Positionen · Stand ${formatDate(depot.latest.date)}` : "Positionen"}
        meta={
          <Button onClick={onPositions}>
            <Icon name="categories" className="app-btn-icon" /> Positionen bearbeiten
          </Button>
        }
      >
        {depot.latest ? (
          <Positions valuation={depot.latest} />
        ) : depot.positions.length > 0 ? (
          <p className="text-small ff-muted app-hint">
            {depot.positions.length === 1 ? "1 Position" : `${depot.positions.length} Positionen`}{" "}
            angelegt, noch ohne Werte.
          </p>
        ) : (
          <p className="text-small ff-muted app-hint">
            Noch keine Positionen. Lege sie hier an oder direkt beim ersten Stichtag.
          </p>
        )}
      </Card>
      <Card title="Stichtage">
        {valuations.error ? (
          <p className="app-alert">{errorMessage(valuations.error)}</p>
        ) : !valuations.data ? (
          <LoadingState />
        ) : valuations.data.length === 0 ? (
          <p className="text-small ff-muted app-hint">Noch keine Stichtage.</p>
        ) : (
          <ul className="ff-rows app-pf-valuations" aria-label="Stichtage">
            {valuations.data.map((v) => (
              <li key={v.id} className="ff-row">
                <span className="ff-row__main">
                  <span className="text-body-strong">{formatDate(v.date)}</span>
                  {v.note && <span className="text-small ff-muted"> · {v.note}</span>}
                </span>
                <span className="ff-row__meta">
                  eingezahlt {formatAmount(cents(v.bookedBalance))} · Gewinn{" "}
                  <Gain gain={v.gain} permille={v.gainPermille} />
                </span>
                <Amount value={cents(v.marketValue)} className="app-prj-strong" />
                <span className="app-pf-row-tools">
                  <Button
                    variant="ghost"
                    aria-label={`Stichtag ${formatDate(v.date)} bearbeiten`}
                    onClick={() => onValuation(v.date, v.id)}
                  >
                    <Icon name="settings" />
                  </Button>
                  <Button
                    variant="ghost"
                    aria-label={`Stichtag ${formatDate(v.date)} löschen`}
                    disabled={remove.isPending}
                    onClick={() => confirmDelete(v)}
                  >
                    <Icon name="trash" />
                  </Button>
                </span>
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  );
}

function ShareBar({ permille }: { permille: number }) {
  return (
    <span className="app-pf-share">
      <span className="app-pf-share__bar" aria-hidden="true">
        <i style={{ width: `${permille / 10}%` }} />
      </span>
      <span className="ff-amount">{formatShare(permille)}</span>
    </span>
  );
}

function Change({ line }: { line: HoldingValuationLine }) {
  if (line.status === "new") return <Tag>neu</Tag>;
  if (line.change === undefined) return <span className="ff-muted">–</span>;
  return (
    <span className={gainClass(line.change)}>
      <Amount value={cents(line.change)} plus className={gainClass(line.change)} />
      {line.changePermille !== undefined && (
        <span className="text-small"> {formatSignedPermille(line.changePermille)}</span>
      )}
    </span>
  );
}

function PositionName({ line }: { line: HoldingValuationLine }) {
  return (
    <>
      <span className="text-body-strong">{line.name}</span>
      {line.savingsPlanEtfId !== undefined && (
        <>
          {" "}
          <Tag>Sparplan</Tag>
        </>
      )}
      {line.status === "removed" && (
        <>
          {" "}
          <Tag>nicht mehr im Depot</Tag>
        </>
      )}
      {line.isin && <div className="text-small ff-muted">{line.isin}</div>}
    </>
  );
}

/** Positions of the latest valuation with units, price, value, share and the change since the previous one. */
function Positions({ valuation }: { valuation: HoldingValuation }) {
  const wide = useMediaQuery("(min-width: 900px)");
  const cashShare =
    valuation.marketValue > 0 ? Math.round((valuation.cash * 1000) / valuation.marketValue) : 0;
  const since = valuation.previousDate
    ? `Veränderung seit ${formatDate(valuation.previousDate)}`
    : "Erster Stichtag, darum keine Veränderung.";
  if (!wide) {
    return (
      <>
        <ul className="ff-rows" aria-label="Positionen">
          {valuation.lines.map((line) => (
            <li key={line.positionId} className="ff-row">
              <span className="ff-row__main">
                <PositionName line={line} />
              </span>
              <span className="ff-row__meta">
                {line.units !== undefined && `${formatUnits(line.units)} Stk. · `}
                {formatShare(line.sharePermille)} · <Change line={line} />
              </span>
              <Amount value={cents(line.value)} />
            </li>
          ))}
          {valuation.cash !== 0 && (
            <li className="ff-row">
              <span className="ff-row__main">Cash im Depot</span>
              <Amount value={cents(valuation.cash)} />
            </li>
          )}
        </ul>
        <p className="text-small ff-muted app-hint">{since}</p>
      </>
    );
  }
  return (
    <>
      <div className="ff-table-wrap">
        <table className="ff-table app-pf-table" aria-label="Positionen">
          <thead>
            <tr>
              <th>Position</th>
              <th className="num">Stück</th>
              <th className="num">Kurs</th>
              <th className="num">Wert</th>
              <th>Anteil</th>
              <th className="num">Veränderung</th>
            </tr>
          </thead>
          <tbody>
            {valuation.lines.map((line) => (
              <tr
                key={line.positionId}
                className={line.status === "removed" ? "app-sp-zero" : undefined}
              >
                <td>
                  <PositionName line={line} />
                </td>
                <td className="num">{formatUnits(line.units)}</td>
                <td className="num">{formatPrice(line.pricePerUnit)}</td>
                <td className="num">
                  <Amount value={cents(line.value)} />
                </td>
                <td>
                  <ShareBar permille={line.sharePermille} />
                </td>
                <td className="num">
                  <Change line={line} />
                </td>
              </tr>
            ))}
            {valuation.cash !== 0 && (
              <tr>
                <td>Cash im Depot</td>
                <td />
                <td />
                <td className="num">
                  <Amount value={cents(valuation.cash)} />
                </td>
                <td>{cashShare > 0 && <ShareBar permille={cashShare} />}</td>
                <td />
              </tr>
            )}
          </tbody>
          <tfoot>
            <tr>
              <td colSpan={3}>Kurswert</td>
              <td className="num">
                <Amount value={cents(valuation.marketValue)} className="app-prj-strong" />
              </td>
              <td colSpan={2} className="text-small ff-muted">
                eingezahlt {formatAmount(cents(valuation.bookedBalance))} · Gewinn{" "}
                <Gain gain={valuation.gain} permille={valuation.gainPermille} />
              </td>
            </tr>
          </tfoot>
        </table>
      </div>
      <p className="text-small ff-muted app-hint">{since}</p>
    </>
  );
}
