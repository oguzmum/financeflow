import { type ReactNode, useState } from "react";
import { Link, useLocation } from "react-router";
import { errorMessage } from "../../api/errors";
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
import { useFinancings, useRepaymentPlans } from "./api";
import { endText, formatShare, isOneOff, kindText, paidShare, splitFinancings } from "./model";
import { SCENARIO_LABEL, planText } from "./repaymentPlan";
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
        Rückzahlung wie BAföG: die App berechnet den Tilgungsplan, bucht jede Rate und zeigt die
        Restschuld.
      </EmptyState>
    );
  } else {
    const { running, paidOff } = splitFinancings(financings.data);
    body = (
      <>
        <BookingErrors financings={financings.data} />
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
        <RepaymentPlans financings={running} />
      </>
    );
  }

  return (
    <>
      <PageHeader
        title="Finanzierungen"
        context="Restschuld aus dem Tilgungsplan · jede Rate wird als Ausgabe gebucht"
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

/** Below the table: the saved repayment plans and the way to a new one (WP-57). */
function RepaymentPlans({ financings }: { financings: readonly FinancingSummary[] }) {
  const plans = useRepaymentPlans();
  const plannable = financings.filter((f) => !isOneOff(f));
  if (plannable.length === 0) return null;
  const saved = (plans.data ?? []).flatMap((plan) => {
    const financing = plannable.find((f) => f.id === plan.financingId);
    return financing ? [{ plan, financing }] : [];
  });
  return (
    <section className="app-rp-plans" aria-label="Tilgungspläne">
      {saved.length > 0 && (
        <>
          <h2 className="ff-card__title">Tilgungspläne</h2>
          <ul className="ff-rows">
            {saved.map(({ plan, financing }) => (
              <li key={financing.id}>
                <Link
                  className="ff-row app-row-tap"
                  to={`${ROUTES.repaymentPlan}?finanzierung=${financing.id}`}
                >
                  <span className="ff-row__main">
                    <span className="text-body-strong">{financing.name}</span>
                    <span className="text-small ff-muted">
                      {SCENARIO_LABEL[plan.scenario]}
                      {planText(plan) && ` · ${planText(plan)}`}
                    </span>
                  </span>
                  <span className="ff-row__meta text-small">Ändern</span>
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
      <div>
        <ButtonLink to={ROUTES.repaymentPlan}>Sondertilgung planen</ButtonLink>
      </div>
    </section>
  );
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
