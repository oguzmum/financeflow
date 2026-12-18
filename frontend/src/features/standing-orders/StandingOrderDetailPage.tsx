import { useMutation, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { api } from "../../api/client";
import { ApiError, call, errorMessage } from "../../api/errors";
import { KEYS, useCategories } from "../../api/queries";
import type {
  AmountVersion,
  Occurrence,
  StandingOrder,
  StandingOrderUpdate,
} from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  AmountInput,
  Button,
  Card,
  ErrorState,
  Field,
  Input,
  KIND_LABEL,
  LoadingState,
  PageHeader,
  Tag,
} from "../../components";
import { formatDate, todayIso } from "../../lib/format";
import { cents, formatCents, parseAmountInput } from "../../lib/money";
import { newUuid } from "../../lib/uuid";
import { categoryIndex } from "../bookings/model";
import { OccurrenceButton } from "./OccurrenceButton";
import { useOrder } from "./api";
import {
  INTERVAL_LABEL,
  NAME_MAX,
  NOTE_MAX,
  STATUS_LABEL,
  scheduleText,
  validateAmountChange,
  versionTags,
} from "./model";
import { CategoryOrTarget } from "./parts";
import { useCaptureEnabled } from "../../app/systemInfo";
import { PlanningOnlyNotice } from "../../app/CaptureNotice";

/**
 * One standing order (design "Detail"): fixed fields read-only, name, amount, end date and note editable, amount history with
 * "Betragsänderung hinzufügen", the next 3 and last 6 occurrences with Aussetzen / Rückgängig, Beenden and Löschen.
 */
export function StandingOrderDetailPage() {
  const id = Number(useParams().id);
  const order = useOrder(id);
  const [status, setStatus] = useState<string>();
  const [failure, setFailure] = useState<string>();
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

  if (!Number.isSafeInteger(id) || order.isError) {
    return (
      <>
        <BackLink />
        <ErrorState title="Dauerauftrag nicht geladen">
          {order.error ? errorMessage(order.error) : "Unbekannter Dauerauftrag."}
        </ErrorState>
      </>
    );
  }
  if (!order.data) {
    return (
      <>
        <BackLink />
        <LoadingState />
      </>
    );
  }
  const data = order.data;
  return (
    <>
      <BackLink accountId={data.account.id} />
      <PageHeader
        title={data.name}
        context={[
          KIND_LABEL[data.kind],
          data.kind === "transfer" && data.toAccount
            ? `${data.account.name} → ${data.toAccount.name}`
            : data.account.name,
          scheduleText(data.interval, data.anchorDate),
          `seit ${formatDate(data.anchorDate)}`,
          data.endDate && `${data.ended ? "beendet" : "bis"} ${formatDate(data.endDate)}`,
        ]
          .filter(Boolean)
          .join(" · ")}
        actions={<HeaderActions order={data} report={report} />}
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
      <div className="app-so-detail">
        <div className="app-so-detail__col">
          <OrderCard
            key={`${data.name}-${data.endDate}-${data.note}-${data.upcoming[0]?.amount}`}
            order={data}
            report={report}
          />
          <AmountsCard order={data} report={report} />
        </div>
        <OccurrencesCard order={data} report={report} />
      </div>
    </>
  );
}

type Report = { onDone: (message: string) => void; onError: (message: string) => void };

function BackLink({ accountId }: { accountId?: number }) {
  return (
    <Link
      className="text-small app-so-back"
      to={accountId ? `${ROUTES.standingOrders}?konto=${accountId}` : ROUTES.standingOrders}
    >
      ‹ Daueraufträge
    </Link>
  );
}

/** Beenden (date picker, default today) and Löschen (second click; the server decides). */
function HeaderActions({ order, report }: { order: StandingOrder; report: Report }) {
  const client = useQueryClient();
  const navigate = useNavigate();
  const [ending, setEnding] = useState(false);
  const [endDate, setEndDate] = useState(todayIso);
  const [confirmDelete, setConfirmDelete] = useState(false);

  const end = useMutation({
    mutationFn: (date: string) =>
      call<StandingOrder>(() =>
        api.POST("/standing-orders/{standingOrderId}/end", {
          params: { path: { standingOrderId: order.id } },
          body: { endDate: date },
        }),
      ),
    onSuccess: async (updated) => {
      await client.invalidateQueries({ queryKey: KEYS.standingOrders });
      setEnding(false);
      report.onDone(`Beendet: letzte Ausführung bis ${formatDate(updated.endDate ?? endDate)}.`);
    },
    onError: (error) => report.onError(errorMessage(error)),
  });
  const remove = useMutation({
    mutationFn: () =>
      call<unknown>(() =>
        api.DELETE("/standing-orders/{standingOrderId}", {
          params: { path: { standingOrderId: order.id } },
        }),
      ),
    onSuccess: async () => {
      client.removeQueries({ queryKey: [...KEYS.standingOrders, "order", order.id] });
      await client.invalidateQueries({ queryKey: KEYS.standingOrders });
      navigate(`${ROUTES.standingOrders}?konto=${order.account.id}`, {
        state: { status: `Dauerauftrag „${order.name}“ gelöscht.` },
      });
    },
    onError: (error) => {
      setConfirmDelete(false);
      report.onError(errorMessage(error));
    },
  });
  const busy = end.isPending || remove.isPending;

  return (
    <>
      {ending ? (
        <form
          className="app-so-end"
          onSubmit={(event) => {
            event.preventDefault();
            if (!busy && endDate) end.mutate(endDate);
          }}
        >
          <Field label="Letzte Ausführung">
            {(control) => (
              <Input
                {...control}
                type="date"
                required
                value={endDate}
                onChange={(event) => setEndDate(event.target.value)}
              />
            )}
          </Field>
          <Button type="submit" variant="primary" disabled={busy || !endDate}>
            Beenden bestätigen
          </Button>
          <Button variant="ghost" disabled={busy} onClick={() => setEnding(false)}>
            Abbrechen
          </Button>
        </form>
      ) : (
        !order.ended && (
          <Button disabled={busy} onClick={() => setEnding(true)}>
            Beenden
          </Button>
        )
      )}
      <Button
        variant="danger"
        disabled={busy}
        onClick={() => (confirmDelete ? remove.mutate() : setConfirmDelete(true))}
      >
        {confirmDelete ? "Wirklich löschen?" : "Löschen"}
      </Button>
    </>
  );
}

/** Amount for an input field: `82000` → `"820,00"`. */
function amountInput(value: number): string {
  return formatCents(cents(value)).replace(/\s*€$/, "");
}

type OrderErrors = { name?: string; amount?: string; endDate?: string; note?: string };

/**
 * "Auftrag": fixed fields read-only; name, amount, end date and note editable (ADR-0009 §1). A changed amount applies
 * from the next execution on (the server adds an amount version there).
 */
function OrderCard({ order, report }: { order: StandingOrder; report: Report }) {
  const capture = useCaptureEnabled();
  const client = useQueryClient();
  const categories = useCategories();
  const index = categories.data ? categoryIndex(categories.data) : new Map();
  const next = order.upcoming[0];
  const [name, setName] = useState(order.name);
  const [amount, setAmount] = useState(next ? amountInput(next.amount) : "");
  const [endDate, setEndDate] = useState(order.endDate ?? "");
  const [note, setNote] = useState(order.note ?? "");
  const [error, setError] = useState<OrderErrors>({});

  const save = useMutation({
    mutationFn: (body: StandingOrderUpdate) =>
      call<StandingOrder>(() =>
        api.PUT("/standing-orders/{standingOrderId}", {
          params: { path: { standingOrderId: order.id } },
          body,
        }),
      ),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: KEYS.standingOrders });
      report.onDone("Gespeichert.");
    },
    onError: (failure) => {
      const fields = failure instanceof ApiError ? failure.fieldErrors() : {};
      const message = errorMessage(failure);
      if (fields.name || /Name/.test(message)) setError({ name: fields.name ?? message });
      else if (fields.amount || /Betrag/.test(message))
        setError({ amount: fields.amount ?? message });
      else if (fields.endDate || /letzte Ausführung|Ende/.test(message))
        setError({ endDate: fields.endDate ?? message });
      else if (fields.note || /Notiz/.test(message)) setError({ note: fields.note ?? message });
      else report.onError(message);
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return;
    const errors: OrderErrors = {};
    const trimmedName = name.trim();
    if (trimmedName === "") errors.name = "Name fehlt.";
    else if (trimmedName.length > NAME_MAX) errors.name = `Höchstens ${NAME_MAX} Zeichen.`;
    const newAmount = next ? parseAmountInput(amount) : null;
    if (next && amount.trim() === "") errors.amount = "Betrag fehlt.";
    else if (next && newAmount === null)
      errors.amount = "Betrag ungültig, größer als 0, z. B. 42,90.";
    if (endDate && endDate < order.anchorDate)
      errors.endDate = "Die letzte Ausführung liegt vor der ersten.";
    if (Object.keys(errors).length > 0) {
      setError(errors);
      return;
    }
    setError({});
    const trimmed = note.trim();
    save.mutate({
      ...(trimmedName !== order.name && { name: trimmedName }),
      ...(next && newAmount !== null && newAmount !== next.amount && { amount: newAmount }),
      ...(endDate && { endDate }),
      ...(trimmed && { note: trimmed }),
    });
  }

  return (
    <Card title="Auftrag">
      <form className="app-form" noValidate onSubmit={submit}>
        <dl className="app-split-list app-so-fixed">
          <dt className="ff-muted">Art</dt>
          <dd>{KIND_LABEL[order.kind]}</dd>
          <dt className="ff-muted">{order.kind === "transfer" ? "Von Konto" : "Konto"}</dt>
          <dd>{order.account.name}</dd>
          <dt className="ff-muted">{order.kind === "transfer" ? "Nach Konto" : "Kategorie"}</dt>
          <dd>
            {order.kind === "transfer" ? (
              order.toAccount?.name
            ) : (
              <CategoryOrTarget category={order.category} index={index} />
            )}
          </dd>
          <dt className="ff-muted">Intervall</dt>
          <dd>{INTERVAL_LABEL[order.interval]}</dd>
          <dt className="ff-muted">Erste Ausführung</dt>
          <dd>{formatDate(order.anchorDate)}</dd>
          <dt className="ff-muted">Gebucht ab</dt>
          <dd>{capture ? formatDate(order.bookFrom) : "—, Erfassung aus"}</dd>
        </dl>
        <p className="text-small ff-muted app-hint">
          Art, Konto, Kategorie, Intervall und Tag sind fest. Zum Ändern beenden und neu anlegen.
        </p>
        <hr className="app-divider" />
        <div className="ff-capture__row">
          <Field label="Name" error={error.name}>
            {(control) => (
              <Input
                {...control}
                maxLength={NAME_MAX}
                value={name}
                onChange={(event) => {
                  setName(event.target.value);
                  setError({});
                }}
              />
            )}
          </Field>
          {next && (
            <Field
              label="Betrag"
              error={error.amount}
              help={`Gilt ab der nächsten Ausführung (${formatDate(next.dueDate)})`}
            >
              {(control) => (
                <AmountInput
                  {...control}
                  placeholder="0,00"
                  value={amount}
                  onChange={(event) => {
                    setAmount(event.target.value);
                    setError({});
                  }}
                />
              )}
            </Field>
          )}
        </div>
        <div className="ff-capture__row">
          <Field label="Letzte Ausführung" error={error.endDate} help="Leer: unbefristet">
            {(control) => (
              <Input
                {...control}
                type="date"
                value={endDate}
                onChange={(event) => {
                  setEndDate(event.target.value);
                  setError({});
                }}
              />
            )}
          </Field>
          <Field label="Notiz" error={error.note}>
            {(control) => (
              <Input
                {...control}
                maxLength={NOTE_MAX}
                placeholder="optional"
                value={note}
                onChange={(event) => {
                  setNote(event.target.value);
                  setError({});
                }}
              />
            )}
          </Field>
        </div>
        <div>
          <Button type="submit" variant="primary" disabled={save.isPending}>
            {save.isPending ? "Speichert …" : "Speichern"}
          </Button>
        </div>
      </form>
    </Card>
  );
}

/** Amount history with "aktuell" / "geplant" and the amount change form (one Idempotency-Key per opened form). */
function AmountsCard({ order, report }: { order: StandingOrder; report: Report }) {
  const [form, setForm] = useState<number>();
  const tags = versionTags(order.amounts, todayIso());
  return (
    <Card
      title="Betrag"
      meta={
        !order.ended &&
        form === undefined && (
          <Button
            variant="ghost"
            className="app-card-link"
            onClick={() => setForm((n) => (n ?? 0) + 1)}
          >
            Betragsänderung hinzufügen
          </Button>
        )
      }
    >
      <div className="ff-table-wrap">
        <table className="ff-table">
          <thead>
            <tr>
              <th>Gültig ab</th>
              <th className="num">Betrag</th>
              <th>
                <span className="app-visually-hidden">Stand</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {order.amounts.map((version, i) => (
              <tr key={version.validFrom}>
                <td>{formatDate(version.validFrom)}</td>
                <td className="num">
                  <Amount value={cents(version.amount)} kind={order.kind} />
                </td>
                <td>{tags[i] && <Tag>{tags[i]}</Tag>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {form !== undefined && (
        <AmountChangeForm
          key={form}
          order={order}
          onDone={(message) => {
            setForm(undefined);
            if (message) report.onDone(message);
          }}
        />
      )}
      <p className="text-small ff-muted app-hint app-so-card-foot">
        Schon gebuchte Ausführungen bleiben, wie sie sind.
      </p>
    </Card>
  );
}

function AmountChangeForm({
  order,
  onDone,
}: {
  order: StandingOrder;
  onDone: (message?: string) => void;
}) {
  const client = useQueryClient();
  const [validFrom, setValidFrom] = useState(order.upcoming[0]?.dueDate ?? todayIso());
  const [amount, setAmount] = useState("");
  const [errors, setErrors] = useState<{ validFrom?: string; amount?: string }>({});
  const [message, setMessage] = useState<string>();
  const [key, setKey] = useState(newUuid);

  const save = useMutation({
    mutationFn: (input: AmountVersion) =>
      call<StandingOrder>(() =>
        api.POST("/standing-orders/{standingOrderId}/amounts", {
          params: { path: { standingOrderId: order.id }, header: { "Idempotency-Key": key } },
          body: input,
        }),
      ),
    onSuccess: async (_, input) => {
      await client.invalidateQueries({ queryKey: KEYS.standingOrders });
      onDone(`Betragsänderung ab ${formatDate(input.validFrom)} gespeichert.`);
    },
    onError: (error) => {
      if (!(error instanceof ApiError) || !error.problem) {
        setMessage("Keine Verbindung. Einfach nochmal speichern, es entsteht nichts doppelt.");
      } else if (error.code === "CAPTURE_KEY_REUSED") {
        setKey(newUuid());
        setMessage("Diese Änderung wurde schon vorher gespeichert, mit dem alten Inhalt.");
      } else {
        const fields = error.fieldErrors();
        if (fields.validFrom || fields.amount) {
          setErrors({ validFrom: fields.validFrom, amount: fields.amount });
        } else if (/Betrag/.test(error.message)) setErrors({ amount: error.message });
        else if (/gültig|Datum|Ausführung/i.test(error.message))
          setErrors({ validFrom: error.message });
        else setMessage(error.message);
      }
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return;
    const result = validateAmountChange(validFrom, amount, order.anchorDate, order.endDate);
    if (result.errors) {
      setErrors(result.errors);
      return;
    }
    setErrors({});
    setMessage(undefined);
    save.mutate(result.input);
  }

  return (
    <form className="app-form app-so-amount-form" noValidate onSubmit={submit}>
      <div className="ff-capture__row">
        <Field label="Gültig ab" error={errors.validFrom}>
          {(control) => (
            <Input
              {...control}
              type="date"
              required
              value={validFrom}
              onChange={(event) => setValidFrom(event.target.value)}
            />
          )}
        </Field>
        <Field label="Neuer Betrag" error={errors.amount}>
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
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions-end">
        <Button disabled={save.isPending} onClick={() => onDone()}>
          Abbrechen
        </Button>
        <Button type="submit" variant="primary" disabled={save.isPending}>
          {save.isPending ? "Speichert …" : "Betrag speichern"}
        </Button>
      </div>
    </form>
  );
}

/** Next 3 and last 6 occurrences, grouped Geplant / Vergangen, newest first (design "Detail"). */
function OccurrencesCard({ order, report }: { order: StandingOrder; report: Report }) {
  const groups: [string, Occurrence[]][] = [
    ["Geplant", [...order.upcoming].reverse()],
    ["Vergangen", order.recent],
  ];
  return (
    <Card title="Ausführungen" meta="nächste 3 und letzte 6">
      {order.upcoming.length === 0 && order.recent.length === 0 ? (
        <p className="text-small ff-muted app-hint">Keine Ausführungen.</p>
      ) : (
        <div className="ff-table-wrap">
          <table className="ff-table">
            <thead>
              <tr>
                <th>Datum</th>
                <th>Status</th>
                <th className="num">Betrag</th>
                <th className="app-so-col-action">
                  <span className="app-visually-hidden">Aktion</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {groups.map(([label, occurrences]) =>
                occurrences.length === 0
                  ? null
                  : [
                      <tr key={label} className="ff-day">
                        <td colSpan={4}>{label}</td>
                      </tr>,
                      ...occurrences.map((occurrence) => (
                        <tr key={occurrence.dueDate}>
                          <td>{formatDate(occurrence.dueDate)}</td>
                          <td>
                            {occurrence.status === "skipped" ? (
                              <Tag>{STATUS_LABEL.skipped}</Tag>
                            ) : (
                              <span
                                className={
                                  occurrence.status === "planned" ? "text-body-strong" : "ff-muted"
                                }
                              >
                                {STATUS_LABEL[occurrence.status]}
                              </span>
                            )}
                          </td>
                          <td className="num">
                            <Amount
                              value={cents(occurrence.amount)}
                              kind={order.kind}
                              className={
                                occurrence.status === "skipped" ? "app-so-struck" : undefined
                              }
                            />
                          </td>
                          <td>
                            <OccurrenceButton
                              orderId={order.id}
                              name={order.name}
                              dueDate={occurrence.dueDate}
                              status={occurrence.status}
                              {...report}
                            />
                          </td>
                        </tr>
                      )),
                    ],
              )}
            </tbody>
          </table>
        </div>
      )}
      <p className="text-small ff-muted app-hint app-so-card-foot">
        Aussetzen einer gebuchten Ausführung löscht ihre Buchung. Eine gelöschte Buchung gilt
        ebenfalls als ausgesetzt und wird nicht neu angelegt.
      </p>
    </Card>
  );
}
