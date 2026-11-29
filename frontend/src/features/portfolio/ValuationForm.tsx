import { type FormEvent, useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import {
  Amount,
  AmountInput,
  Button,
  ErrorState,
  Field,
  Icon,
  Input,
  LoadingState,
  Tag,
} from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents, parseBalanceInput } from "../../lib/money";
import { useSaveValuation, useValuationDraft } from "./api";
import {
  type HoldingValuationDraft,
  type HoldingValuationInput,
  formTotal,
  formatSignedPermille,
  gainClass,
  gainPermille,
  parseUnits,
  unitsInput,
} from "./model";

type Line = {
  key: string;
  positionId?: number;
  name: string;
  isin: string;
  value: string;
  units: string;
  /** Prefilled from the previous valuation: shows "unverändert" while the value is untouched. */
  previous?: { value: string; units: string };
};

let nextKey = 0;
const newKey = () => `l${++nextKey}`;

function centsText(value: number): string {
  return formatAmount(cents(value)).replace(/\u00a0€$/, "");
}

function linesOf(draft: HoldingValuationDraft): Line[] {
  return draft.lines.map((line) => {
    // A position that is not in the valuation the values come from starts empty (not held)
    const value = line.inPrevious ? centsText(line.value) : "";
    const units = unitsInput(line.units);
    return {
      key: newKey(),
      positionId: line.positionId,
      name: line.name,
      isin: line.isin ?? "",
      value,
      units,
      previous:
        draft.existingValuationId === undefined && line.inPrevious ? { value, units } : undefined,
    };
  });
}

type Props = {
  accountId: number;
  depotName: string;
  today: string;
  /** The date to open: a new valuation's default or the date of the one to edit. */
  initialDate: string;
  /** The valuation opened from the list: saved under its id even when the date is moved. */
  editId?: number;
  onDone: (message?: string) => void;
};

/**
 * Stichtag erfassen / bearbeiten (WP-49, FR-PF-2): one value per position, optional units, cash and a note. The lines
 * are prefilled from the draft (the valuation of that date, else the previous one); a date that already has a
 * valuation opens that one.
 */
export function ValuationForm({ accountId, depotName, today, initialDate, editId, onDone }: Props) {
  const [date, setDate] = useState(initialDate);
  const [loadedFor, setLoadedFor] = useState<string>();
  const valid = /^\d{4}-\d{2}-\d{2}$/.test(date) && date <= today;
  const draft = useValuationDraft(accountId, valid ? date : undefined);
  const save = useSaveValuation(accountId);
  const [lines, setLines] = useState<Line[]>([]);
  const [cash, setCash] = useState("0,00");
  const [note, setNote] = useState("");
  const [touched, setTouched] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [message, setMessage] = useState<string>();

  const data = draft.data;
  const existingId = editId ?? data?.existingValuationId;

  // Prefill when a draft arrives (adjusting state while rendering): always for a stored valuation, else only while
  // nothing was typed. Editing a stored valuation keeps its lines when the date is moved.
  if (data && loadedFor !== data.date && !(editId !== undefined && loadedFor !== undefined)) {
    setLoadedFor(data.date);
    if (data.existingValuationId !== undefined || !touched || lines.length === 0) {
      setLines(linesOf(data));
      setCash(centsText(data.cash));
      setTouched(false);
    }
  }

  const update = (key: string, patch: Partial<Line>) => {
    setTouched(true);
    setLines((current) => current.map((l) => (l.key === key ? { ...l, ...patch } : l)));
  };

  const parsedValues = lines.map((l) =>
    l.value.trim() === "" ? undefined : parseBalanceInput(l.value),
  );
  const parsedCash = cash.trim() === "" ? 0 : parseBalanceInput(cash);
  const total = formTotal(parsedValues, parsedCash ?? 0);
  const gain = data ? total - data.bookedBalance : 0;
  const permille = data ? gainPermille(gain, data.bookedBalance) : undefined;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending || !data) return;
    const local: Record<string, string> = {};
    if (!valid)
      local.date =
        date > today
          ? "Ein Stichtag kann nicht in der Zukunft liegen."
          : "Bitte ein Datum angeben.";
    if (parsedCash === null) local.cash = "Bitte einen Betrag eingeben.";
    const sent: number[] = [];
    const input: HoldingValuationInput = { date, cash: parsedCash ?? 0, lines: [] };
    if (note.trim()) input.note = note.trim();
    lines.forEach((line, index) => {
      const value = parsedValues[index];
      const units = parseUnits(line.units);
      if (value === undefined && line.units.trim() === "" && line.positionId !== undefined) return;
      const at = sent.length;
      if (value === undefined || value === null || value < 0)
        local[`lines[${at}].value`] = "Bitte einen Wert ab 0 € eingeben.";
      if (units === null)
        local[`lines[${at}].units`] = "Stück größer 0, höchstens 6 Nachkommastellen.";
      if (line.positionId === undefined && line.name.trim() === "")
        local[`lines[${at}].name`] = "Bitte einen Namen eingeben.";
      sent.push(index);
      input.lines.push({
        ...(line.positionId !== undefined
          ? { positionId: line.positionId }
          : { name: line.name.trim(), ...(line.isin.trim() ? { isin: line.isin.trim() } : {}) }),
        value: value ?? 0,
        ...(units ? { units } : {}),
      });
    });
    const toLocal = (field: string) => {
      const match = /^lines\[(\d+)\]\.(\w+)$/.exec(field);
      if (!match) return field;
      return `line:${lines[sent[Number(match[1])]!]?.key}.${match[2]}`;
    };
    const mapped = (source: Record<string, string>) =>
      Object.fromEntries(Object.entries(source).map(([k, v]) => [toLocal(k), v]));
    if (Object.keys(local).length > 0) {
      setErrors(mapped(local));
      return;
    }
    setErrors({});
    setMessage(undefined);
    save.mutate(
      { id: existingId, input },
      {
        onSuccess: () =>
          onDone(
            `Stichtag ${formatDate(date)} für ${depotName} gespeichert: ${formatAmount(cents(total))}.`,
          ),
        onError: (failure) => {
          const fields = failure instanceof ApiError ? failure.fieldErrors() : {};
          setErrors(mapped(fields));
          setMessage(Object.keys(fields).length ? undefined : errorMessage(failure));
        },
      },
    );
  }

  const lineError = (line: Line, name: string) => errors[`line:${line.key}.${name}`];

  return (
    <form className="app-form app-pf-form" noValidate onSubmit={submit}>
      <Field
        label="Stichtag"
        error={errors.date}
        help={
          editId !== undefined
            ? undefined
            : existingId !== undefined
              ? "Für dieses Datum gibt es schon einen Stichtag – er wird bearbeitet."
              : data?.previousDate
                ? `Vorbelegt mit dem Stichtag vom ${formatDate(data.previousDate)}`
                : undefined
        }
      >
        {(control) => (
          <Input
            {...control}
            type="date"
            max={today}
            value={date}
            onChange={(event) => {
              setDate(event.target.value);
              setErrors((current) => ({ ...current, date: "" }));
            }}
          />
        )}
      </Field>

      {draft.error ? (
        <ErrorState title="Stichtag nicht geladen">{errorMessage(draft.error)}</ErrorState>
      ) : !data && valid ? (
        <LoadingState />
      ) : (
        <>
          <fieldset className="app-pf-lines">
            <legend className="text-label ff-muted">Positionen · Wert in €</legend>
            {lines.length === 0 && (
              <p className="text-small ff-muted app-hint">
                Noch keine Positionen – füge die erste hinzu oder erfasse nur Cash.
              </p>
            )}
            {lines.map((line) => {
              const unchanged =
                line.previous &&
                line.previous.value === line.value &&
                line.previous.units === line.units;
              return (
                <div key={line.key} className="app-pf-line">
                  {line.positionId === undefined ? (
                    <>
                      <Field label="Name" error={lineError(line, "name")}>
                        {(control) => (
                          <Input
                            {...control}
                            value={line.name}
                            maxLength={60}
                            onChange={(event) => update(line.key, { name: event.target.value })}
                          />
                        )}
                      </Field>
                      <Field label="ISIN (optional)" error={lineError(line, "isin")}>
                        {(control) => (
                          <Input
                            {...control}
                            value={line.isin}
                            maxLength={12}
                            onChange={(event) =>
                              update(line.key, { isin: event.target.value.toUpperCase() })
                            }
                          />
                        )}
                      </Field>
                    </>
                  ) : (
                    <div className="app-pf-line__name">
                      <span className="text-body-strong">{line.name}</span>
                      {line.isin && <span className="text-small ff-muted"> {line.isin}</span>}
                      {unchanged && (
                        <>
                          {" "}
                          <Tag>unverändert</Tag>
                        </>
                      )}
                    </div>
                  )}
                  <Field
                    label={`Wert ${line.name || "neue Position"}`}
                    error={lineError(line, "value")}
                  >
                    {(control) => (
                      <AmountInput
                        {...control}
                        value={line.value}
                        placeholder="nicht im Depot"
                        onFocus={(event) => event.target.select()}
                        onChange={(event) => update(line.key, { value: event.target.value })}
                      />
                    )}
                  </Field>
                  <Field label="Stück (optional)" error={lineError(line, "units")}>
                    {(control) => (
                      <Input
                        {...control}
                        inputMode="decimal"
                        value={line.units}
                        onChange={(event) => update(line.key, { units: event.target.value })}
                      />
                    )}
                  </Field>
                  {line.positionId === undefined && (
                    <Button
                      variant="ghost"
                      aria-label="Neue Position entfernen"
                      onClick={() =>
                        setLines((current) => current.filter((l) => l.key !== line.key))
                      }
                    >
                      <Icon name="trash" />
                    </Button>
                  )}
                </div>
              );
            })}
            <Button
              variant="ghost"
              onClick={() => {
                setTouched(true);
                setLines((current) => [
                  ...current,
                  { key: newKey(), name: "", isin: "", value: "", units: "" },
                ]);
              }}
            >
              <Icon name="plus" className="app-btn-icon" /> Position hinzufügen
            </Button>
            <p className="text-small ff-muted app-hint">
              Wert leer lassen, wenn die Position nicht mehr im Depot ist.
            </p>
          </fieldset>
          <Field
            label="Cash im Depot"
            error={errors.cash}
            help="Verrechnungskonto beim Broker, kann negativ sein"
          >
            {(control) => (
              <AmountInput
                {...control}
                value={cash}
                onChange={(event) => {
                  setTouched(true);
                  setCash(event.target.value);
                }}
              />
            )}
          </Field>
          <Field label="Notiz (optional)" error={errors.note}>
            {(control) => (
              <Input
                {...control}
                value={note}
                maxLength={200}
                onChange={(event) => setNote(event.target.value)}
              />
            )}
          </Field>
          {data && (
            <div className="app-pf-total" aria-live="polite">
              <div>
                <span className="text-label ff-muted">Kurswert</span>{" "}
                <Amount value={cents(total)} className="app-prj-strong" />
              </div>
              <div className="text-small">
                Gewinn ggü. eingezahlt ({formatAmount(cents(data.bookedBalance))}):{" "}
                <Amount value={cents(gain)} plus className={gainClass(gain)} />
                {permille !== undefined && (
                  <span className={gainClass(gain)}> ({formatSignedPermille(permille)})</span>
                )}
              </div>
            </div>
          )}
          {errors.lines && <div className="app-alert">{errors.lines}</div>}
        </>
      )}
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions">
        <Button type="submit" variant="primary" disabled={save.isPending || !data}>
          {existingId !== undefined ? "Änderungen speichern" : "Stichtag speichern"}
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}
