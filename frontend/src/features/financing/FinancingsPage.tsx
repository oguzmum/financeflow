import { type ReactNode, useState } from "react";
import { Link, useLocation } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { FinancingSummary } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  Button,
  ButtonLink,
  EmptyState,
  ErrorState,
  LoadingState,
  PageHeader,
  Sheet,
} from "../../components";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { CreateFinancingForm } from "./FinancingForm";
import { budgetText, planLine } from "./activePlan";
import { useActiveRepaymentPlan, useFinancings } from "./api";
import { endText, formatShare, isOneOff, kindText, paidShare, splitFinancings } from "./model";
import { SCENARIO_LABEL, planText, warnings } from "./repaymentPlan";
import { PlanningOnlyNotice } from "../../app/CaptureNotice";

/** Messages handed over by the detail page after a delete (router state). */
type PageState = { status?: string } | null;

/**
 * Financings (WP-42, ADR-0010): every loan with its current rate, remaining debt today and progress; paid-off ones in
 * a collapsible section; "Finanzierung anlegen" in a side panel from 1200px, a sheet below.
 */
export function FinancingsPage() {
  const financings = useFinancings();
  const location = useLocation();
  const [creating, setCreating] = useState<number>();
  const [status, setStatus] = useState<string | undefined>(
    () => (location.state as PageState)?.status,
  );
  const wide = useMediaQuery("(min-width: 1200px)");

  const openCreate = () => {
    setStatus(undefined);
    setCreating((n) => (n ?? 0) + 1);
  };
  const form = creating !== undefined && (
    <CreateFinancingForm
      key={creating}
      onDone={(created) => {
        setCreating(undefined);
        if (created) setStatus(`Finanzierung „${created.name}“ angelegt.`);
      }}
    />
  );

  let body: ReactNode;
  if (financings.isError) {
    body = (
      <ErrorState title="Finanzierungen nicht geladen">{errorMessage(financings.error)}</ErrorState>
    );
  } else if (!financings.data) {
    body = <LoadingState />;
  } else if (financings.data.length === 0) {
    body = (
      <EmptyState
        title="Noch keine Finanzierungen"
        action={
          <Button variant="primary" onClick={openCreate}>
            Finanzierung anlegen
          </Button>
        }
      >
        Kredite, 0-%-Finanzierungen, Autos mit Schlussrate, Baufinanzierungen oder eine einmalige
        Rückzahlung wie BAföG: die App berechnet alle Raten, bucht jede Rate und zeigt die
        Restschuld.
      </EmptyState>
    );
  } else {
    const { running, paidOff } = splitFinancings(financings.data);
    body = (
      <>
        <BookingErrors financings={financings.data} />
        <PlanCard financings={running} />
        {running.length > 0 ? (
          <FinancingList financings={running} label="Laufende Finanzierungen" />
        ) : (
          <p className="text-small ff-muted">Alle Finanzierungen sind abbezahlt.</p>
        )}
        {paidOff.length > 0 && (
          <details className="app-closed">
            <summary className="app-closed__summary text-body-strong">
              Abbezahlt ({paidOff.length})
            </summary>
            <FinancingList financings={paidOff} label="Abbezahlte Finanzierungen" />
          </details>
        )}
      </>
    );
  }

  return (
    <>
      <PageHeader
        title="Finanzierungen"
        context="Restschuld aus der Ratenübersicht · jede Rate wird als Ausgabe gebucht"
        actions={
          <Button variant="primary" onClick={openCreate}>
            Finanzierung anlegen
          </Button>
        }
      />
      <PlanningOnlyNotice />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}
      <div className="app-split">
        <div className="app-split__main app-fin">{body}</div>
        {wide && form && (
          <aside
            className="ff-card app-split__panel app-so-panel"
            aria-label="Finanzierung anlegen"
          >
            <h2 className="ff-card__title">Finanzierung anlegen</h2>
            {form}
          </aside>
        )}
      </div>
      {!wide && (
        <Sheet
          open={creating !== undefined}
          onClose={() => setCreating(undefined)}
          title="Finanzierung anlegen"
        >
          {form}
        </Sheet>
      )}
    </>
  );
}

/**
 * Above the table: the one repayment plan over all financings (WP-57, WP-59). It is created once and only edited
 * after that; what it means for a financing stands in that financing's row.
 */
function PlanCard({ financings }: { financings: readonly FinancingSummary[] }) {
  const { data } = useActiveRepaymentPlan();
  const accounts = useAccounts();
  if (!data || !financings.some((f) => !isOneOff(f))) return null;
  const { active, problem } = data;
  const exists = active !== undefined || problem !== undefined;
  const name = (id: number) => accounts.data?.find((a) => a.id === id)?.name ?? "Konto";
  const leading = financings.find((f) => f.id === active?.plan.financingId);
  const issues = active ? warnings(active.scenario, name, active.settings.mainAccountId) : [];
  return (
    <section className="ff-card app-rp-plan" aria-label="Mein Tilgungsplan">
      <div className="app-rp-plan__main">
        <h2 className="ff-card__title">Mein Tilgungsplan</h2>
        <p className="text-small ff-muted app-hint">
          {exists
            ? "Gilt für alle deine Finanzierungen."
            : "Ein Plan für alle deine Finanzierungen: wie viel du jeden Monat zurücklegst und ob sich Sondertilgungen lohnen."}
        </p>
        {problem && (
          <div className="app-alert" role="alert">
            Lässt sich nicht mehr berechnen: {problem}
          </div>
        )}
        {active && (
          <>
            {leading && (
              <p className="app-hint">
                {leading.name}:{" "}
                {[SCENARIO_LABEL[active.plan.scenario], planText(active.plan)]
                  .filter(Boolean)
                  .join(" · ")}
              </p>
            )}
            <p className="app-hint">Budget: {budgetText(active.settings)}</p>
            {issues.length === 0 ? (
              <p className="text-body-strong app-hint">Geht alles auf.</p>
            ) : (
              <ul className="app-rp-warnings text-small" aria-label="Hinweise">
                {issues.map((text) => (
                  <li key={text}>{text}</li>
                ))}
              </ul>
            )}
          </>
        )}
      </div>
      <ButtonLink
        to={
          active
            ? `${ROUTES.repaymentPlan}?finanzierung=${active.plan.financingId}`
            : ROUTES.repaymentPlan
        }
      >
        {exists ? "Tilgungsplan öffnen" : "Tilgungsplan erstellen"}
      </ButtonLink>
    </section>
  );
}

/** What the plan means for one financing; nothing without a plan or once it is paid off. */
function PlanLine({ financing }: { financing: FinancingSummary }) {
  const active = useActiveRepaymentPlan().data?.active;
  const accounts = useAccounts();
  if (!active || !accounts.data || financing.paidOff) return null;
  const name = (id: number) => accounts.data.find((a) => a.id === id)?.name ?? "Konto";
  return <span className="text-small app-rp-line">{planLine(active, financing, name)}</span>;
}

/** Financings whose last booking failed a ledger rule, with the server's message (like standing orders). */
function BookingErrors({ financings }: { financings: readonly FinancingSummary[] }) {
  const failed = financings.filter((f) => f.bookingError);
  if (failed.length === 0) return null;
  return (
    <div className="app-so-error" role="alert">
      <p className="text-body-strong app-hint">
        {failed.length === 1
          ? "1 Finanzierung konnte nicht buchen"
          : `${failed.length} Finanzierungen konnten nicht buchen`}
      </p>
      <ul className="app-so-error__list">
        {failed.map((f) => (
          <li key={f.id} className="text-small">
            <Link to={`${ROUTES.financings}/${f.id}`}>{f.name}</Link>: {f.bookingError}
          </li>
        ))}
      </ul>
      <p className="text-small ff-muted app-hint">
        Nach dem Beheben wird beim nächsten Lauf neu versucht.
      </p>
    </div>
  );
}

function Progress({ financing }: { financing: FinancingSummary }) {
  const share = paidShare(financing);
  return (
    <div className="app-fin-progress">
      <div
        className="app-fin-progress__bar"
        role="img"
        aria-label={`${formatShare(share)} getilgt`}
      >
        <i style={{ width: `${share * 100}%` }} />
      </div>
      <span className="text-small ff-muted">{formatShare(share)}</span>
    </div>
  );
}

function FinancingList({
  financings,
  label,
}: {
  financings: readonly FinancingSummary[];
  label: string;
}) {
  return (
    <>
      <div className="ff-table-wrap app-only-wide">
        <table className="ff-table app-fin-table" aria-label={label}>
          <thead>
            <tr>
              <th>Name</th>
              <th>Konto</th>
              <th className="num">Rate</th>
              <th className="num">Restschuld heute</th>
              <th>Getilgt</th>
              <th>Ende</th>
            </tr>
          </thead>
          <tbody>
            {financings.map((f) => {
              const end = endText(f);
              return (
                <tr key={f.id}>
                  <td>
                    <Link className="text-body-strong" to={`${ROUTES.financings}/${f.id}`}>
                      {f.name}
                    </Link>
                    <div className="text-small ff-muted">{kindText(f)}</div>
                    <PlanLine financing={f} />
                  </td>
                  <td>{f.account.name}</td>
                  <td className="num">
                    {isOneOff(f) ? (
                      "einmalig"
                    ) : (
                      <Amount value={cents(f.installment)} kind="transfer" />
                    )}
                  </td>
                  <td className="num">
                    <Amount value={cents(f.remainingToday)} kind="transfer" />
                  </td>
                  <td>
                    <Progress financing={f} />
                  </td>
                  <td>
                    <div className={f.assumed ? "app-fin-assumed-text" : undefined}>{end.main}</div>
                    {end.sub && <div className="text-small ff-muted">{end.sub}</div>}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      <ul className="ff-rows app-only-narrow" aria-label={label}>
        {financings.map((f) => {
          const end = endText(f);
          return (
            <li key={f.id}>
              <Link className="ff-row app-row-tap app-fin-row" to={`${ROUTES.financings}/${f.id}`}>
                <span className="ff-row__main">
                  <span className="text-body-strong">{f.name}</span>
                  <span className="text-small ff-muted">
                    {f.account.name} · {end.main}
                  </span>
                  <PlanLine financing={f} />
                  <Progress financing={f} />
                </span>
                <span className="ff-row__meta">
                  <Amount value={cents(f.remainingToday)} kind="transfer" />
                  <span className="text-small ff-muted">
                    {isOneOff(f) ? (
                      "einmalig"
                    ) : (
                      <>
                        Rate <Amount value={cents(f.installment)} kind="transfer" />
                      </>
                    )}
                  </span>
                </span>
              </Link>
            </li>
          );
        })}
      </ul>
    </>
  );
}
