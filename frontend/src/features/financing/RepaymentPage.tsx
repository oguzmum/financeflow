import { useState } from "react";
import { Link, useParams } from "react-router";
import { errorMessage } from "../../api/errors";
import type { Financing, RepaymentComparison } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  AmountInput,
  Button,
  Card,
  ErrorState,
  Field,
  Input,
  LoadingState,
  PageHeader,
} from "../../components";
import { formatDate, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { formatPermille } from "../savings-plan/model";
import { useAddExtraPayment, useFinancing, useRepaymentComparison } from "./api";
import {
  type RepaymentForm,
  VARIANT_LABEL,
  initialRepaymentForm,
  validateRepaymentForm,
} from "./repayment";

/** "Is an early repayment worth it?" (WP-56, ADR-0014): keep the investment, savings account, or repay. */
export function RepaymentPage() {
  const id = Number(useParams().id);
  const financing = useFinancing(id);
  return (
    <>
      <Link
        className="text-small app-so-back"
        to={Number.isSafeInteger(id) ? `${ROUTES.financings}/${id}` : ROUTES.financings}
      >
        ‹ {financing.data?.name ?? "Finanzierung"}
      </Link>
      {!Number.isSafeInteger(id) || financing.isError ? (
        <ErrorState title="Finanzierung nicht geladen">
          {financing.error ? errorMessage(financing.error) : "Unbekannte Finanzierung."}
        </ErrorState>
      ) : financing.data ? (
        <Comparison financing={financing.data} />
      ) : (
        <LoadingState />
      )}
    </>
  );
}

function Comparison({ financing }: { financing: Financing }) {
  const today = todayIso();
  const [form, setForm] = useState(() =>
    initialRepaymentForm(financing.nextPayment?.dueDate ?? ""),
  );
  const [touched, setTouched] = useState<Partial<Record<keyof RepaymentForm, boolean>>>({});
  const [status, setStatus] = useState<string>();
  const [failure, setFailure] = useState<string>();
  const { input, errors } = validateRepaymentForm(form, today);
  const debounced = useDebounced(input ? JSON.stringify(input) : undefined);
  const settled = input !== undefined && JSON.stringify(input) === debounced;
  const comparison = useRepaymentComparison(financing.id, settled ? input : undefined);
  const plan = useAddExtraPayment(financing.id, {
    onDone: (message) => {
      setFailure(undefined);
      setStatus(message);
    },
    onError: setFailure,
  });

  const bind = (field: keyof RepaymentForm) => ({
    value: form[field],
    onChange: (event: { target: { value: string } }) => {
      setForm({ ...form, [field]: event.target.value });
      setTouched({ ...touched, [field]: true });
      setStatus(undefined);
      setFailure(undefined);
    },
  });
  const error = (field: keyof RepaymentForm) => (touched[field] ? errors?.[field] : undefined);
  const percent = (field: keyof RepaymentForm, label: string, help?: string) => (
    <Field label={label} help={help} error={error(field)}>
      {(control) => (
        <div className="ff-input-wrap">
          <Input {...control} {...bind(field)} inputMode="decimal" className="ff-input--amount" />
          <span className="ff-input-wrap__suffix" aria-hidden="true">
            %
          </span>
        </div>
      )}
    </Field>
  );

  return (
    <>
      <PageHeader title="Sondertilgung prüfen" context={financing.name} />
      <Card title="Annahmen">
        <div className="app-rp-inputs">
          <Field label="Betrag" help="heutiger Wert der Anlage" error={error("amount")}>
            {(control) => <AmountInput {...control} {...bind("amount")} placeholder="0,00" />}
          </Field>
          <Field label="Am" error={error("date")}>
            {(control) => <Input {...control} {...bind("date")} type="date" />}
          </Field>
          <Field
            label="Steuer beim Verkauf"
            help="auf den bisherigen Gewinn, nach Freibetrag"
            error={error("saleTax")}
          >
            {(control) => <AmountInput {...control} {...bind("saleTax")} />}
          </Field>
          {percent("fee", "Gebühr der Bank", "steht im Kreditvertrag")}
          {percent("returnRate", "Rendite der Anlage p. a.")}
          {percent("savingsRate", "Tagesgeldzins p. a.")}
          {percent("gainsTax", "Steuer auf künftige Gewinne", "Aktienfonds meist 18,5 %")}
        </div>
      </Card>
      {status && (
        <p className="app-status" role="status">
          {status} <Link to={`${ROUTES.financings}/${financing.id}`}>Zum Tilgungsplan</Link>
        </p>
      )}
      {failure && (
        <div className="app-alert" role="alert">
          {failure}
        </div>
      )}
      {!input ? (
        <p className="text-small ff-muted app-hint">
          Bitte Betrag und Annahmen ausfüllen, dann erscheint der Vergleich.
        </p>
      ) : status ? null : comparison.isError ? (
        <div className="app-alert" role="alert">
          {errorMessage(comparison.error)}
        </div>
      ) : comparison.data ? (
        <Result
          result={comparison.data}
          returnPermille={input.returnPermille}
          planning={plan.isPending}
          onPlan={() =>
            plan.mutate({ dueDate: input.date, amount: comparison.data.repayment.amount })
          }
        />
      ) : (
        <LoadingState />
      )}
    </>
  );
}

function Result({
  result,
  returnPermille,
  planning,
  onPlan,
}: {
  result: RepaymentComparison;
  returnPermille: number;
  planning: boolean;
  onPlan: () => void;
}) {
  const { repayment: r, breakEvenPermille } = result;
  return (
    <>
      <Card title="Vergleich" meta={`Stand ${formatDate(result.horizon)}`}>
        <div className="ff-table-wrap app-only-wide">
          <table className="ff-table" aria-label="Vergleich">
            <thead>
              <tr>
                <th>Variante</th>
                <th className="num">Wert am Ende</th>
                <th className="num">Unterschied</th>
                <th className="num">Sofort verfügbar</th>
              </tr>
            </thead>
            <tbody>
              {result.variants.map((v) => (
                <tr key={v.kind}>
                  <td>
                    {VARIANT_LABEL[v.kind]}
                    {v.kind === result.best && (
                      <span className="ff-tag app-rp-best">rechnerisch vorn</span>
                    )}
                  </td>
                  <td className="num">
                    <Amount value={cents(v.endValue)} kind="transfer" />
                  </td>
                  <td className="num">
                    {v.kind === "keep" ? "–" : <Amount value={cents(v.differenceToKeep)} plus />}
                  </td>
                  <td className="num">
                    <Amount value={cents(v.available)} kind="transfer" />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <ul className="ff-rows app-only-narrow" aria-label="Vergleich">
          {result.variants.map((v) => (
            <li key={v.kind} className="app-rp-row">
              <span className="text-body-strong">{VARIANT_LABEL[v.kind]}</span>
              <Amount value={cents(v.endValue)} kind="transfer" />
              <span className="text-small ff-muted">
                sofort verfügbar <Amount value={cents(v.available)} kind="transfer" />
              </span>
              <span className="text-small">
                {v.kind !== "keep" && <Amount value={cents(v.differenceToKeep)} plus />}
              </span>
              {v.kind === result.best && (
                <span className="text-small">
                  <strong>rechnerisch vorn</strong>
                </span>
              )}
            </li>
          ))}
        </ul>
        {breakEvenPermille !== undefined && (
          <p className="text-small app-rp-hint">
            Angelegt lassen lohnt sich ab <strong>{formatPermille(breakEvenPermille)}</strong>{" "}
            Rendite pro Jahr. Angenommen sind {formatPermille(returnPermille)}.
          </p>
        )}
      </Card>
      <Card
        title="Wenn du tilgst"
        meta={
          <Button variant="primary" disabled={planning} onClick={onPlan}>
            Als Sondertilgung einplanen
          </Button>
        }
      >
        <dl className="app-fin-facts text-small">
          <Fact label="Sondertilgung" value={r.amount} />
          <Fact label="Gebühr" value={r.fee} />
          {r.leftover > 0 && <Fact label="Bleibt übrig" value={r.leftover} />}
          <Fact label="Gesparte Zinsen" value={r.interestSaved} />
          <Fact label="Letzte Zahlung bisher" value={r.lastPaymentBefore} />
          <Fact label="Letzte Zahlung danach" value={r.lastPaymentAfter} />
          <div>
            <dt className="ff-muted">Abbezahlt am</dt>
            <dd>{formatDate(r.payoffDate)}</dd>
          </div>
        </dl>
        <p className="text-small ff-muted app-hint">
          Eingeplant wird nur die Sondertilgung, nicht die Gebühr. Getilgtes Geld ist nicht mehr
          verfügbar. Vorher bei der Bank klären, ob die Teiltilgung erlaubt ist und die Rate gleich
          bleibt.
        </p>
      </Card>
      <p className="text-small ff-muted app-hint">
        Annahmen: konstante Rendite und Zinsen, gesparte Raten gehen aufs Tagesgeld, keine Steuer
        auf Tagesgeldzinsen. Die Steuer auf den bisherigen Gewinn fällt beim Behalten am Ende an.
        Eine Rechnung, keine Anlageberatung.
      </p>
    </>
  );
}

function Fact({ label, value }: { label: string; value: number }) {
  return (
    <div>
      <dt className="ff-muted">{label}</dt>
      <dd>
        <Amount value={cents(value)} kind="transfer" />
      </dd>
    </div>
  );
}
