import { type FormEvent, type ReactNode, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { errorMessage } from "../../api/errors";
import type { Financing, FinancingPayment } from "../../api/types";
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
  Sheet,
} from "../../components";
import { formatDate, todayIso } from "../../lib/format";
import { cents, parseAmountInput, parseBalanceInput } from "../../lib/money";
import { DebtChart } from "./DebtChart";
import { PayoffCard } from "./PayoffCard";
import { PaymentButton } from "./PaymentButton";
import {
  useAddBalanceCheck,
  useAddExtraPayment,
  useAddTerms,
  useDeleteExtraPayment,
  useDeleteFinancing,
  useDeleteTerms,
  useFinancing,
  useSchedule,
  useUpdateFinancing,
} from "./api";
import {
  NAME_MAX,
  NOTE_MAX,
  PAYMENT_STATUS_LABEL,
  type YearGroup,
  formatRate,
  formatShare,
  groupByYear,
  initiallyOpenYears,
  isOneOff,
  monthYearSlash,
  paidShare,
  parseRate,
  rowLabel,
} from "./model";
import { useCaptureEnabled } from "../../app/systemInfo";
import { PlanningOnlyNotice } from "../../app/CaptureNotice";

type Report = { onDone: (message: string) => void; onError: (message: string) => void };

/**
 * One financing (design "Finanzierung Detail"): summary, remaining-debt chart (assumption dashed), the schedule with
 * collapsible years and Aussetzen / Rückgängig per payment, terms history, extra payments and balance checks.
 */
export function FinancingDetailPage() {
  const id = Number(useParams().id);
  const financing = useFinancing(id);
  const schedule = useSchedule(id);
  const [status, setStatus] = useState<string>();
  const [failure, setFailure] = useState<string>();
  const [checking, setChecking] = useState(false);
  const report: Report = {
    onDone: (message) => {
      setFailure(undefined);
      setStatus(message);
    },
    onError: (message) => {
      setStatus(undefined);
      setFailure(message);
    },
  };

  if (!Number.isSafeInteger(id) || financing.isError) {
    return (
      <>
        <BackLink />
        <ErrorState title="Finanzierung nicht geladen">
          {financing.error ? errorMessage(financing.error) : "Unbekannte Finanzierung."}
        </ErrorState>
      </>
    );
  }
  if (!financing.data) {
    return (
      <>
        <BackLink />
        <LoadingState />
      </>
    );
  }
  const data = financing.data;
  const today = todayIso();
  const oneOff = isOneOff(data);
  return (
    <>
      <BackLink />
      <PageHeader
        title={data.name}
        context={[
          data.account.name,
          data.category &&
            [data.category.main, data.category.subcategory].filter(Boolean).join(" › "),
          ...(oneOff
            ? ["Einmalzahlung"]
            : [
                `${formatRate(data.interestRate)} Sollzins`,
                `seit ${formatDate(data.firstDueDate)}`,
              ]),
        ]
          .filter(Boolean)
          .join(" · ")}
        actions={
          <>
            {!data.paidOff && (
              <Button onClick={() => setChecking(true)}>Restschuld abgleichen</Button>
            )}
            <DeleteButton financing={data} report={report} />
          </>
        }
      />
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
      {data.bookingError && (
        <div className="app-so-error" role="alert">
          <p className="text-body-strong app-hint">Letzte Buchung fehlgeschlagen</p>
          <p className="text-small app-hint">{data.bookingError}</p>
          <p className="text-small ff-muted app-hint">
            Nach dem Beheben wird beim nächsten Lauf neu versucht.
          </p>
        </div>
      )}
      <Summary financing={data} />
      <PayoffCard financing={data} />
      {!oneOff && (
        <Card title="Restschuld" meta={data.assumed ? "gestrichelt: Annahme" : undefined}>
          {schedule.data ? (
            <DebtChart
              principal={data.principal}
              firstDueDate={data.firstDueDate}
              rows={schedule.data}
              today={today}
            />
          ) : schedule.isError ? (
            <p className="text-small ff-muted">{errorMessage(schedule.error)}</p>
          ) : (
            <LoadingState />
          )}
          {data.assumed && data.fixedRateEnd && (
            <p className="text-small app-fin-assumed-hint">
              Ab {monthYearSlash(firstAssumedDate(data) ?? data.fixedRateEnd)} mit angenommenem
              Anschlusszins
              {data.assumedRate !== undefined && ` von ${formatRate(data.assumedRate)}`}. Bitte die
              echten Konditionen eintragen, sobald die Bank sie nennt.
            </p>
          )}
        </Card>
      )}
      <div className="app-fin-detail">
        <div className="app-fin-detail__col">
          <DetailsCard key={`${data.name}-${data.note}`} financing={data} report={report} />
          {!oneOff && <TermsCard financing={data} report={report} today={today} />}
          <ExtraPaymentsCard financing={data} report={report} today={today} />
          <ChecksCard financing={data} />
        </div>
        <ScheduleCard
          financing={data}
          rows={schedule.data}
          error={schedule.isError ? errorMessage(schedule.error) : undefined}
          today={today}
          report={report}
        />
      </div>
      <Sheet open={checking} onClose={() => setChecking(false)} title="Restschuld abgleichen">
        {checking && (
          <CheckForm
            financing={data}
            today={today}
            onDone={(message) => {
              setChecking(false);
              if (message) report.onDone(message);
            }}
            onError={report.onError}
          />
        )}
      </Sheet>
    </>
  );
}

function firstAssumedDate(financing: Financing): string | undefined {
  return financing.terms.find((t) => t.assumed)?.validFrom;
}

function BackLink() {
  return (
    <Link className="text-small app-so-back" to={ROUTES.financings}>
      ‹ Finanzierungen
    </Link>
  );
}

function DeleteButton({ financing, report }: { financing: Financing; report: Report }) {
  const navigate = useNavigate();
  const [confirm, setConfirm] = useState(false);
  const remove = useDeleteFinancing(financing.id, {
    onError: (message) => {
      setConfirm(false);
      report.onError(message);
    },
    onDeleted: () =>
      navigate(ROUTES.financings, {
        state: { status: `Finanzierung „${financing.name}“ gelöscht.` },
      }),
  });
  return confirm ? (
    <Button variant="danger" disabled={remove.isPending} onClick={() => remove.mutate()}>
      Wirklich löschen?
    </Button>
  ) : (
    <Button variant="ghost" onClick={() => setConfirm(true)}>
      Löschen
    </Button>
  );
}

function Figure({ label, children, sub }: { label: string; children: ReactNode; sub?: ReactNode }) {
  return (
    <div className="ff-card app-fin-figure">
      <span className="text-label ff-muted">{label}</span>
      <span className="text-heading">{children}</span>
      {sub && <span className="text-small ff-muted">{sub}</span>}
    </div>
  );
}

function Summary({ financing: f }: { financing: Financing }) {
  const next = f.nextPayment;
  const oneOff = isOneOff(f);
  return (
    <div className="app-fin-figures">
      <Figure label="Restschuld heute" sub={`${formatShare(paidShare(f))} getilgt`}>
        <Amount value={cents(f.remainingToday)} kind="transfer" />
      </Figure>
      <Figure
        label={oneOff ? "Nächste Zahlung" : "Nächste Rate"}
        sub={
          next
            ? `am ${formatDate(next.dueDate)}${rowLabel(next, oneOff) ? ` · ${rowLabel(next, oneOff)}` : ""}`
            : undefined
        }
      >
        {next ? <Amount value={cents(next.payment)} kind="transfer" /> : "–"}
      </Figure>
      {f.fixedRateEnd ? (
        <Figure
          label="Ende Zinsbindung"
          sub={
            f.remainingAtFixedRateEnd !== undefined ? (
              <>
                Restschuld dann <Amount value={cents(f.remainingAtFixedRateEnd)} kind="transfer" />
              </>
            ) : undefined
          }
        >
          {formatDate(f.fixedRateEnd)}
        </Figure>
      ) : f.balloon && !oneOff ? (
        <Figure label="Schlussrate" sub={`am ${formatDate(f.balloon.dueDate)}`}>
          <Amount value={cents(f.balloon.payment)} kind="transfer" />
        </Figure>
      ) : null}
      <Figure
        label={f.paidOff ? "Abbezahlt am" : "Abbezahlt"}
        sub={
          !oneOff && (
            <>
              Zinsen gesamt <Amount value={cents(f.totalInterest)} kind="transfer" />
              {f.assumed && " (mit Annahme)"}
            </>
          )
        }
      >
        <span className={f.assumed ? "app-fin-assumed-text" : undefined}>
          {formatDate(f.payoffDate)}
        </span>
      </Figure>
    </div>
  );
}

function DetailsCard({ financing, report }: { financing: Financing; report: Report }) {
  const capture = useCaptureEnabled();
  const oneOff = isOneOff(financing);
  const [name, setName] = useState(financing.name);
  const [note, setNote] = useState(financing.note ?? "");
  const [error, setError] = useState<string>();
  const update = useUpdateFinancing(financing.id, report);
  const dirty = name !== financing.name || note !== (financing.note ?? "");

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!name.trim()) {
      setError("Bitte einen Namen eingeben.");
      return;
    }
    setError(undefined);
    update.mutate({ name: name.trim(), ...(note.trim() && { note: note.trim() }) });
  }

  return (
    <Card title="Vertrag">
      <dl className="app-fin-facts text-small">
        <div>
          <dt className="ff-muted">{oneOff ? "Betrag" : "Darlehensbetrag"}</dt>
          <dd>
            <Amount value={cents(financing.principal)} kind="transfer" />
          </dd>
        </div>
        <div>
          <dt className="ff-muted">{oneOff ? "Fällig am" : "Erste Rate"}</dt>
          <dd>{formatDate(financing.firstDueDate)}</dd>
        </div>
        {financing.lastDueDate && !oneOff && (
          <div>
            <dt className="ff-muted">Schlussrate am</dt>
            <dd>{formatDate(financing.lastDueDate)}</dd>
          </div>
        )}
        <div>
          <dt className="ff-muted">Gebucht ab</dt>
          <dd>{capture ? formatDate(financing.bookFrom) : "—, Erfassung aus"}</dd>
        </div>
      </dl>
      <form className="app-form" noValidate onSubmit={submit}>
        <Field label="Name" error={error}>
          {(control) => (
            <Input
              {...control}
              maxLength={NAME_MAX}
              value={name}
              onChange={(event) => setName(event.target.value)}
            />
          )}
        </Field>
        <Field label="Notiz">
          {(control) => (
            <Input
              {...control}
              maxLength={NOTE_MAX}
              placeholder="optional"
              value={note}
              onChange={(event) => setNote(event.target.value)}
            />
          )}
        </Field>
        {dirty && (
          <div className="app-form__actions-end">
            <Button type="submit" variant="primary" disabled={update.isPending}>
              Speichern
            </Button>
          </div>
        )}
      </form>
    </Card>
  );
}

function TermsCard({
  financing,
  report,
  today,
}: {
  financing: Financing;
  report: Report;
  today: string;
}) {
  const [adding, setAdding] = useState(false);
  const [validFrom, setValidFrom] = useState("");
  const [rate, setRate] = useState("");
  const [installment, setInstallment] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const add = useAddTerms(financing.id, {
    onDone: (message) => {
      setAdding(false);
      setValidFrom("");
      setRate("");
      setInstallment("");
      report.onDone(message);
    },
    onError: report.onError,
  });
  const remove = useDeleteTerms(financing.id, report);

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsedRate = parseRate(rate);
    const parsedInstallment = parseAmountInput(installment);
    const next: Record<string, string> = {};
    if (!validFrom || validFrom <= today) next.validFrom = "Bitte ein Datum nach heute wählen.";
    if (parsedRate === null) next.rate = "Bitte den Zins in % eingeben, z. B. 4,0.";
    if (parsedInstallment === null) next.installment = "Bitte die Rate eingeben.";
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    add.mutate({ validFrom, interestRate: parsedRate!, installment: parsedInstallment! });
  }

  return (
    <Card
      title="Konditionen"
      meta={
        !financing.paidOff &&
        !adding && (
          <Button variant="ghost" onClick={() => setAdding(true)}>
            Änderung hinzufügen
          </Button>
        )
      }
    >
      <table className="ff-table app-fin-terms" aria-label="Konditionen">
        <thead>
          <tr>
            <th>Ab</th>
            <th className="num">Sollzins</th>
            <th className="num">Rate</th>
            <th>
              <span className="app-visually-hidden">Aktion</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {financing.terms.map((t, index) => (
            <tr key={t.validFrom} className={t.assumed ? "app-fin-row--assumed" : undefined}>
              <td>
                {formatDate(t.validFrom)}
                {t.assumed && <span className="ff-tag app-assumed-tag">Annahme</span>}
              </td>
              <td className="num">{formatRate(t.interestRate)}</td>
              <td className="num">
                <Amount value={cents(t.installment)} kind="transfer" />
              </td>
              <td className="num">
                {index > 0 && t.validFrom > today && (
                  <Button
                    variant="ghost"
                    className="app-so-action"
                    disabled={remove.isPending}
                    aria-label={`Konditionen ab ${formatDate(t.validFrom)} löschen`}
                    onClick={() => remove.mutate(t.validFrom)}
                  >
                    Löschen
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {adding && (
        <form className="app-form" noValidate onSubmit={submit} aria-label="Konditionen ändern">
          <div className="ff-capture__row">
            <Field label="Gültig ab" error={errors.validFrom} help="Ab dieser Rate">
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  value={validFrom}
                  onChange={(event) => setValidFrom(event.target.value)}
                />
              )}
            </Field>
            <Field label="Sollzins p. a." error={errors.rate}>
              {(control) => (
                <Input
                  {...control}
                  inputMode="decimal"
                  placeholder="0,00"
                  value={rate}
                  onChange={(event) => setRate(event.target.value)}
                />
              )}
            </Field>
            <Field label="Rate" error={errors.installment}>
              {(control) => (
                <AmountInput
                  {...control}
                  placeholder="0,00"
                  value={installment}
                  onChange={(event) => setInstallment(event.target.value)}
                />
              )}
            </Field>
          </div>
          <p className="text-small ff-muted app-hint">
            Ersetzt eine Annahme ab diesem Datum; der Plan wird neu berechnet.
          </p>
          <div className="app-form__actions-end">
            <Button onClick={() => setAdding(false)}>Abbrechen</Button>
            <Button type="submit" variant="primary" disabled={add.isPending}>
              Speichern
            </Button>
          </div>
        </form>
      )}
    </Card>
  );
}

function ExtraPaymentsCard({
  financing,
  report,
  today,
}: {
  financing: Financing;
  report: Report;
  today: string;
}) {
  const [adding, setAdding] = useState(false);
  const [dueDate, setDueDate] = useState("");
  const [amount, setAmount] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const add = useAddExtraPayment(financing.id, {
    onDone: (message) => {
      setAdding(false);
      setDueDate("");
      setAmount("");
      report.onDone(message);
    },
    onError: report.onError,
  });
  const remove = useDeleteExtraPayment(financing.id, report);

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsed = parseAmountInput(amount);
    const next: Record<string, string> = {};
    if (!dueDate || dueDate <= today) next.dueDate = "Bitte ein Datum nach heute wählen.";
    if (parsed === null) next.amount = "Bitte einen Betrag eingeben.";
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    add.mutate({ dueDate, amount: parsed! });
  }

  return (
    <Card
      title="Sondertilgungen"
      meta={
        !financing.paidOff &&
        !adding && (
          <Button variant="ghost" onClick={() => setAdding(true)}>
            Sondertilgung planen
          </Button>
        )
      }
    >
      {financing.extraPayments.length === 0 ? (
        <p className="text-small ff-muted app-hint">
          {isOneOff(financing)
            ? "Keine. Eine Sondertilgung vorab verringert die Einmalzahlung."
            : "Keine. Eine Sondertilgung verkürzt die Laufzeit, die Rate bleibt gleich."}
        </p>
      ) : (
        <table className="ff-table" aria-label="Sondertilgungen">
          <thead>
            <tr>
              <th>Am</th>
              <th className="num">Betrag</th>
              <th>Status</th>
              <th>
                <span className="app-visually-hidden">Aktion</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {financing.extraPayments.map((e) => (
              <tr key={e.dueDate}>
                <td>{formatDate(e.dueDate)}</td>
                <td className="num">
                  <Amount value={cents(e.amount)} kind="transfer" />
                </td>
                <td className="text-small">{PAYMENT_STATUS_LABEL[e.status]}</td>
                <td className="num">
                  {e.fromPlan && (
                    <Link
                      className="text-small"
                      to={`${ROUTES.repaymentPlan}?finanzierung=${financing.id}`}
                    >
                      aus dem Tilgungsplan
                    </Link>
                  )}
                  {!e.fromPlan && e.dueDate > today && e.status === "planned" && (
                    <Button
                      variant="ghost"
                      className="app-so-action"
                      disabled={remove.isPending}
                      aria-label={`Sondertilgung am ${formatDate(e.dueDate)} löschen`}
                      onClick={() => remove.mutate(e.dueDate)}
                    >
                      Löschen
                    </Button>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {adding && (
        <form className="app-form" noValidate onSubmit={submit} aria-label="Sondertilgung planen">
          <div className="ff-capture__row">
            <Field label="Am" error={errors.dueDate}>
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  value={dueDate}
                  onChange={(event) => setDueDate(event.target.value)}
                />
              )}
            </Field>
            <Field label="Betrag" error={errors.amount}>
              {(control) => (
                <AmountInput
                  {...control}
                  placeholder="0,00"
                  value={amount}
                  onChange={(event) => setAmount(event.target.value)}
                />
              )}
            </Field>
          </div>
          <div className="app-form__actions-end">
            <Button onClick={() => setAdding(false)}>Abbrechen</Button>
            <Button type="submit" variant="primary" disabled={add.isPending}>
              Speichern
            </Button>
          </div>
        </form>
      )}
    </Card>
  );
}

function ChecksCard({ financing }: { financing: Financing }) {
  return (
    <Card title="Abgleich mit der Bank">
      {financing.balanceChecks.length === 0 ? (
        <p className="text-small ff-muted app-hint">
          Noch kein Abgleich. Weicht die Restschuld auf dem Kontoauszug ab, über „Restschuld
          abgleichen“ eintragen: der Plan rechnet ab dort mit dem Wert der Bank.
        </p>
      ) : (
        <table className="ff-table" aria-label="Abgleich mit der Bank">
          <thead>
            <tr>
              <th>Am</th>
              <th className="num">Laut Bank</th>
              <th className="num">Berechnet</th>
              <th className="num">Abweichung</th>
            </tr>
          </thead>
          <tbody>
            {financing.balanceChecks.map((c) => (
              <tr key={c.date}>
                <td>{formatDate(c.date)}</td>
                <td className="num">
                  <Amount value={cents(c.remaining)} kind="transfer" />
                </td>
                <td className="num">
                  <Amount value={cents(c.computed)} kind="transfer" />
                </td>
                <td className="num">
                  <Amount value={cents(c.remaining - c.computed)} plus />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </Card>
  );
}

function CheckForm({
  financing,
  today,
  onDone,
  onError,
}: {
  financing: Financing;
  today: string;
  onDone: (message?: string) => void;
  onError: (message: string) => void;
}) {
  const [date, setDate] = useState(today);
  const [remaining, setRemaining] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const add = useAddBalanceCheck(financing.id, { onDone, onError });

  function submit(event: FormEvent) {
    event.preventDefault();
    const parsed = remaining.trim() ? parseBalanceInput(remaining) : null;
    const next: Record<string, string> = {};
    if (!date || date > today) next.date = "Bitte ein Datum bis heute wählen.";
    if (parsed === null || parsed < 0) next.remaining = "Bitte die Restschuld als Betrag eingeben.";
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    add.mutate({ date, remaining: parsed! });
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <p className="text-small ff-muted app-hint">
        Berechnet heute: <Amount value={cents(financing.remainingToday)} kind="transfer" />. Der
        Wert der Bank gilt ab diesem Tag, die Raten danach werden neu berechnet.
      </p>
      <div className="ff-capture__row">
        <Field label="Stand vom" error={errors.date}>
          {(control) => (
            <Input
              {...control}
              type="date"
              max={today}
              value={date}
              onChange={(event) => setDate(event.target.value)}
            />
          )}
        </Field>
        <Field label="Restschuld laut Bank" error={errors.remaining}>
          {(control) => (
            <AmountInput
              {...control}
              placeholder="0,00"
              value={remaining}
              onChange={(event) => setRemaining(event.target.value)}
            />
          )}
        </Field>
      </div>
      <div className="app-form__actions-end">
        <Button onClick={() => onDone()}>Abbrechen</Button>
        <Button type="submit" variant="primary" disabled={add.isPending}>
          Abgleichen
        </Button>
      </div>
    </form>
  );
}

// --- schedule ----------------------------------------------------------------------------------------------------------

function rowClass(row: FinancingPayment): string | undefined {
  return (
    [
      row.kind === "extra" && "app-fin-row--extra",
      row.balloon && "app-fin-row--balloon",
      row.assumed && "app-fin-row--assumed",
      row.status === "skipped" && "app-so-struck",
    ]
      .filter(Boolean)
      .join(" ") || undefined
  );
}

function paymentName(financing: Financing, row: FinancingPayment): string {
  return row.kind === "extra" ? `${financing.name} · Sondertilgung` : financing.name;
}

function RowLabel({ row, oneOff }: { row: FinancingPayment; oneOff: boolean }) {
  const label = rowLabel(row, oneOff);
  return (
    <>
      {label && <span className="ff-tag app-fin-kind-tag">{label}</span>}
      {row.assumed && <span className="ff-tag app-assumed-tag">Annahme</span>}
    </>
  );
}

function ScheduleCard({
  financing,
  rows,
  error,
  today,
  report,
}: {
  financing: Financing;
  rows?: FinancingPayment[];
  error?: string;
  today: string;
  report: Report;
}) {
  const [open, setOpen] = useState<Set<number>>();
  const [selected, setSelected] = useState<FinancingPayment>();

  let content: ReactNode;
  if (error) content = <p className="text-small ff-muted">{error}</p>;
  else if (!rows) content = <LoadingState />;
  else {
    const groups = groupByYear(rows);
    const openYears = open ?? initiallyOpenYears(groups, today);
    const toggle = (year: number) => {
      const next = new Set(openYears);
      if (next.has(year)) next.delete(year);
      else next.add(year);
      setOpen(next);
    };
    content = (
      <div className="app-fin-years">
        {groups.map((group) => (
          <YearSection
            key={group.year}
            group={group}
            open={openYears.has(group.year)}
            onToggle={() => toggle(group.year)}
            financing={financing}
            report={report}
            onSelect={setSelected}
          />
        ))}
      </div>
    );
  }

  const close = () => setSelected(undefined);
  return (
    <Card title="Ratenübersicht" className="app-fin-schedule">
      {content}
      <Sheet
        open={selected !== undefined}
        onClose={close}
        title={
          selected
            ? `${rowLabel(selected, isOneOff(financing)) ?? "Rate"} ${formatDate(selected.dueDate)}`
            : "Zahlung"
        }
      >
        {selected && (
          <div className="app-form">
            <dl className="app-fin-facts text-small">
              <div>
                <dt className="ff-muted">Zahlung</dt>
                <dd>
                  <Amount value={cents(selected.payment)} kind="transfer" />
                </dd>
              </div>
              <div>
                <dt className="ff-muted">Zins</dt>
                <dd>
                  <Amount value={cents(selected.interest)} kind="transfer" />
                </dd>
              </div>
              <div>
                <dt className="ff-muted">Tilgung</dt>
                <dd>
                  <Amount value={cents(selected.principal)} kind="transfer" />
                </dd>
              </div>
              <div>
                <dt className="ff-muted">Restschuld danach</dt>
                <dd>
                  <Amount value={cents(selected.remaining)} kind="transfer" />
                </dd>
              </div>
              <div>
                <dt className="ff-muted">Status</dt>
                <dd>{PAYMENT_STATUS_LABEL[selected.status]}</dd>
              </div>
            </dl>
            <PaymentButton
              financingId={financing.id}
              name={paymentName(financing, selected)}
              dueDate={selected.dueDate}
              kind={selected.kind}
              status={selected.status}
              look="block"
              onDone={(message) => {
                close();
                report.onDone(message);
              }}
              onError={(message) => {
                close();
                report.onError(message);
              }}
            />
          </div>
        )}
      </Sheet>
    </Card>
  );
}

function YearSection({
  group,
  open,
  onToggle,
  financing,
  report,
  onSelect,
}: {
  group: YearGroup;
  open: boolean;
  onToggle: () => void;
  financing: Financing;
  report: Report;
  onSelect: (row: FinancingPayment) => void;
}) {
  const counts = [
    group.installments === 1 ? "1 Rate" : `${group.installments} Raten`,
    group.extras > 0 &&
      (group.extras === 1 ? "1 Sondertilgung" : `${group.extras} Sondertilgungen`),
  ]
    .filter(Boolean)
    .join(", ");
  return (
    <section className="app-fin-year" aria-label={`Jahr ${group.year}`}>
      <button type="button" className="app-fin-year__head" aria-expanded={open} onClick={onToggle}>
        <span className="text-body-strong">
          {open ? "▾" : "▸"} {group.year}
        </span>
        <span className="text-small ff-muted">
          {counts}
          {group.assumed && " · Annahme"}
        </span>
        <span className="text-small">
          Restschuld Ende <Amount value={cents(group.remainingEnd)} kind="transfer" />
        </span>
      </button>
      {open && (
        <>
          <div className="ff-table-wrap app-only-wide">
            <table className="ff-table app-fin-plan" aria-label={`Ratenübersicht ${group.year}`}>
              <thead>
                <tr>
                  <th>Monat</th>
                  <th className="num">Rate</th>
                  <th className="num">Zins</th>
                  <th className="num">Tilgung</th>
                  <th className="num">Restschuld</th>
                  <th>Status</th>
                  <th>
                    <span className="app-visually-hidden">Aktion</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {group.rows.map((row) => (
                  <tr key={`${row.dueDate}-${row.kind}`} className={rowClass(row)}>
                    <td>
                      {formatDate(row.dueDate)} <RowLabel row={row} oneOff={isOneOff(financing)} />
                    </td>
                    <td className="num">
                      <Amount value={cents(row.payment)} kind="transfer" />
                    </td>
                    <td className="num">
                      <Amount value={cents(row.interest)} kind="transfer" />
                    </td>
                    <td className="num">
                      <Amount value={cents(row.principal)} kind="transfer" />
                    </td>
                    <td className="num">
                      <Amount value={cents(row.remaining)} kind="transfer" />
                    </td>
                    <td className="text-small">{PAYMENT_STATUS_LABEL[row.status]}</td>
                    <td className="num">
                      <PaymentButton
                        financingId={financing.id}
                        name={paymentName(financing, row)}
                        dueDate={row.dueDate}
                        kind={row.kind}
                        status={row.status}
                        onDone={report.onDone}
                        onError={report.onError}
                      />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <ul className="ff-rows app-only-narrow" aria-label={`Ratenübersicht ${group.year}`}>
            {group.rows.map((row) => (
              <li key={`${row.dueDate}-${row.kind}`} className={rowClass(row)}>
                <button type="button" className="ff-row app-row-tap" onClick={() => onSelect(row)}>
                  <span className="ff-row__main">
                    <span className="text-body-strong">
                      {formatDate(row.dueDate)} <RowLabel row={row} oneOff={isOneOff(financing)} />
                    </span>
                    <span className="text-small ff-muted">
                      Zins <Amount value={cents(row.interest)} kind="transfer" /> · Rest{" "}
                      <Amount value={cents(row.remaining)} kind="transfer" />
                    </span>
                  </span>
                  <span className="ff-row__meta">
                    <Amount value={cents(row.payment)} kind="transfer" />
                    <span className="text-small ff-muted">{PAYMENT_STATUS_LABEL[row.status]}</span>
                  </span>
                </button>
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}
