import { useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import type { EtfStatus, SavingsPlan, SavingsPlanAllocation } from "../../api/types";
import {
  Amount,
  AmountInput,
  Button,
  EmptyState,
  Field,
  Icon,
  Input,
  Legend,
  Select,
  Tag,
} from "../../components";
import { formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useReplaceSavingsPlan } from "./api";
import {
  TOTAL_PERMILLE,
  etfColor,
  formatPermille,
  parsePermille,
  permilleInput,
  sumProblem,
} from "./model";

export const STATUS_LABEL: Record<EtfStatus, string> = { held: "gehalten", planned: "geplant" };

type RateProps = {
  text: string;
  onText: (text: string) => void;
  error?: string;
  help: string;
  overwritten: boolean;
  onReset: () => void;
};

/** "Monatliche Sparrate" with its source and a reset link when overwritten. */
export function RateField({ text, onText, error, help, overwritten, onReset }: RateProps) {
  return (
    <Field
      label="Monatliche Sparrate"
      error={error}
      className="app-sp-rate"
      help={
        <>
          {help}
          {overwritten && (
            <>
              {" · "}
              <button type="button" className="app-sp-link" onClick={onReset}>
                zurücksetzen
              </button>
            </>
          )}
        </>
      }
    >
      {(control) => (
        <AmountInput {...control} value={text} onChange={(e) => onText(e.target.value)} />
      )}
    </Field>
  );
}

/** Stacked bar of the target shares, one segment per ETF above 0 %, labelled in the legend. */
export function ShareBar({
  etfs,
}: {
  etfs: readonly { id: number; name: string; targetPermille: number }[];
}) {
  const parts = etfs
    .map((etf, index) => ({ etf, color: etfColor(index) }))
    .filter(({ etf }) => etf.targetPermille > 0);
  const label = parts.map(({ etf }) => `${etf.name} ${formatPermille(etf.targetPermille)}`);
  return (
    <div className="app-sp-bar">
      <div
        className="ff-meter app-sp-meter"
        role="img"
        aria-label={`Ziel-Aufteilung: ${label.join(", ")}`}
      >
        {parts.map(({ etf, color }) => (
          <i
            key={etf.id}
            style={{ width: `${(etf.targetPermille / TOTAL_PERMILLE) * 100}%`, background: color }}
          />
        ))}
      </div>
      <Legend items={parts.map(({ color }, i) => ({ label: label[i]!, color }))} />
    </div>
  );
}

type ViewProps = {
  plan: SavingsPlan;
  allocation?: SavingsPlanAllocation;
  rate: number | null;
  wide: boolean;
};

/** The stored list with the € per month of the current rate (FR-ETF-2). */
export function AllocationView({ plan, allocation, rate, wide }: ViewProps) {
  const amountOf = (id: number) => allocation?.items.find((item) => item.etfId === id)?.amount;
  const problem = sumProblem(plan.sumPermille);
  // WP-49: actual shares from the depots' latest valuations, only when a position is linked
  const actual = plan.etfs.some((etf) => etf.actualPermille !== undefined);
  const euro = (id: number) => {
    const amount = amountOf(id);
    return amount === undefined ? (
      <span className="ff-muted">–</span>
    ) : (
      <Amount value={cents(amount)} />
    );
  };

  return (
    <>
      <ShareBar etfs={plan.etfs} />
      {wide ? (
        <div className="ff-table-wrap">
          <table className="ff-table" aria-label="ETF-Aufteilung">
            <thead>
              <tr>
                <th>ETF</th>
                <th>Status</th>
                <th className="num">Ziel</th>
                {actual && <th className="num">Ist-%</th>}
                {actual && <th className="num">Abweichung</th>}
                <th className="num">€ pro Monat</th>
              </tr>
            </thead>
            <tbody>
              {plan.etfs.map((etf) => (
                <tr key={etf.id} className={etf.targetPermille === 0 ? "app-sp-zero" : undefined}>
                  <td>
                    <div className="text-body-strong">{etf.name}</div>
                    {etf.isin && <div className="text-mono ff-muted">{etf.isin}</div>}
                    {etf.note && <div className="text-small ff-muted">{etf.note}</div>}
                  </td>
                  <td>
                    <Tag>{STATUS_LABEL[etf.status]}</Tag>
                  </td>
                  <td className="num">
                    <span className="ff-amount">{formatPermille(etf.targetPermille)}</span>
                  </td>
                  {actual && (
                    <td className="num">
                      {etf.actualPermille === undefined ? (
                        <span className="ff-muted">–</span>
                      ) : (
                        <span className="ff-amount">{formatPermille(etf.actualPermille)}</span>
                      )}
                    </td>
                  )}
                  {actual && (
                    <td className="num">
                      <Deviation etf={etf} />
                    </td>
                  )}
                  <td className="num">{euro(etf.id)}</td>
                </tr>
              ))}
            </tbody>
            <tfoot>
              <tr>
                <td colSpan={2}>Summe</td>
                <td className="num">
                  <SumCell sum={plan.sumPermille} />
                </td>
                {actual && <td colSpan={2} />}
                <td className="num">
                  {allocation ? <Amount value={cents(allocation.sum)} /> : "–"}
                </td>
              </tr>
            </tfoot>
          </table>
        </div>
      ) : (
        <ul className="ff-rows app-rows" aria-label="ETF-Aufteilung">
          {plan.etfs.map((etf) => (
            <li key={etf.id} className="ff-row">
              <span className="ff-row__main">{etf.name}</span>
              <span className="ff-row__meta">
                {formatPermille(etf.targetPermille)} · {STATUS_LABEL[etf.status]}
                {etf.actualPermille !== undefined && (
                  <> · Ist {formatPermille(etf.actualPermille)}</>
                )}
              </span>
              {euro(etf.id)}
            </li>
          ))}
          <li className="ff-row app-sp-sumrow">
            <span className="ff-row__main">Summe</span>
            <span className="ff-row__meta">
              <SumCell sum={plan.sumPermille} />
            </span>
            {allocation ? <Amount value={cents(allocation.sum)} /> : <span>–</span>}
          </li>
        </ul>
      )}
      {actual && plan.actualAsOf && (
        <p className="text-small ff-muted app-footnote">
          Ist-% aus dem Stichtag vom {formatDate(plan.actualAsOf)}, nur mit Depot-Positionen
          verknüpfte ETFs. Abweichung = Ist − Ziel in Prozentpunkten.
        </p>
      )}
      {problem ? (
        <p className="text-small app-sp-danger" role="status">
          Die Anteile ergeben {formatPermille(plan.sumPermille)}: {problem}. Bitte die Aufteilung
          bearbeiten.
        </p>
      ) : (
        rate === null && (
          <p className="text-small ff-muted app-footnote">
            Sparrate eingeben, dann steht hier der Betrag pro ETF.
          </p>
        )
      )}
      {allocation && rate !== null && rate % 100 !== 0 && (
        <p className="text-small ff-muted app-footnote">
          Ganze Euro pro ETF; die Cent der Sparrate gehen an das ETF mit dem größten Anteil.
        </p>
      )}
    </>
  );
}

/** Ist − Ziel in percentage points, one decimal; a dash without an actual share. */
function Deviation({ etf }: { etf: SavingsPlan["etfs"][number] }) {
  if (etf.actualPermille === undefined) return <span className="ff-muted">–</span>;
  const diff = etf.actualPermille - etf.targetPermille;
  const text = formatPermille(diff).replace("%", "Pp.");
  return (
    <span className={`ff-amount${Math.abs(diff) >= 50 ? " app-sp-danger" : ""}`}>
      {diff > 0 ? "+" : ""}
      {text}
    </span>
  );
}

function SumCell({ sum }: { sum: number }) {
  const problem = sumProblem(sum);
  return (
    <span className={problem ? "app-sp-danger" : undefined}>
      <span className="ff-amount">{formatPermille(sum)}</span>
      {problem && <span className="text-small"> ({problem})</span>}
    </span>
  );
}

// --- edit mode ---------------------------------------------------------------------------------------------------

type DraftRow = {
  key: string;
  id?: number;
  /** Depot positions linked to the stored ETF (WP-49): removing it clears their link. */
  linked: number;
  name: string;
  isin: string;
  status: EtfStatus;
  percent: string;
  note: string;
};

let nextKey = 0;
const newRow = (): DraftRow => ({
  key: `new-${nextKey++}`,
  name: "",
  isin: "",
  status: "planned",
  percent: "0,0",
  note: "",
  linked: 0,
});

/** Edit mode for the whole list (add, remove, reorder, change %); saved as a whole only at 100,0 %. */
export function AllocationEditor({
  plan,
  startWithNew,
  onDone,
}: {
  plan: SavingsPlan;
  startWithNew: boolean;
  onDone: () => void;
}) {
  const [rows, setRows] = useState<DraftRow[]>(() => {
    const stored = plan.etfs.map((etf) => ({
      key: `etf-${etf.id}`,
      id: etf.id,
      name: etf.name,
      isin: etf.isin ?? "",
      status: etf.status,
      percent: permilleInput(etf.targetPermille),
      note: etf.note ?? "",
      linked: etf.linkedPositions,
    }));
    return startWithNew ? [...stored, newRow()] : stored;
  });
  const replace = useReplaceSavingsPlan();
  const errors = replace.error instanceof ApiError ? replace.error.fieldErrors() : {};

  const permilles = rows.map((row) => parsePermille(row.percent));
  const sum = permilles.reduce<number>((total, p) => total + (p ?? 0), 0);
  const problem = rows.length > 0 ? sumProblem(sum) : null;
  const invalid = permilles.some((p) => p === null) || rows.some((row) => !row.name.trim());
  const canSave = !problem && !invalid && !replace.isPending;

  const update = (index: number, patch: Partial<DraftRow>) =>
    setRows((current) => current.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  const move = (index: number, by: number) =>
    setRows((current) => {
      const next = [...current];
      const [row] = next.splice(index, 1);
      next.splice(index + by, 0, row!);
      return next;
    });

  const save = () =>
    replace.mutate(
      rows.map((row, i) => ({
        id: row.id,
        name: row.name.trim(),
        isin: row.isin.trim() || undefined,
        status: row.status,
        targetPermille: permilles[i]!,
        note: row.note.trim() || undefined,
      })),
      { onSuccess: onDone },
    );

  return (
    <div className="app-sp-editor">
      <ul className="app-sp-edit-list" aria-label="ETFs bearbeiten">
        {rows.map((row, i) => {
          const field = (name: string) => errors[`etfs[${i}].${name}`];
          const label = row.name.trim() || `ETF ${i + 1}`;
          return (
            <li key={row.key} className="app-sp-edit-row">
              <div className="app-sp-move">
                <Button
                  variant="ghost"
                  aria-label={`${label} nach oben`}
                  disabled={i === 0}
                  onClick={() => move(i, -1)}
                >
                  <Icon name="up" />
                </Button>
                <Button
                  variant="ghost"
                  aria-label={`${label} nach unten`}
                  disabled={i === rows.length - 1}
                  onClick={() => move(i, 1)}
                >
                  <Icon name="down" />
                </Button>
              </div>
              <Field label="Name" error={field("name")} className="app-sp-name">
                {(control) => (
                  <Input
                    {...control}
                    value={row.name}
                    maxLength={60}
                    onChange={(e) => update(i, { name: e.target.value })}
                  />
                )}
              </Field>
              <Field label="ISIN" error={field("isin")} className="app-sp-isin">
                {(control) => (
                  <Input
                    {...control}
                    value={row.isin}
                    maxLength={14}
                    autoCapitalize="characters"
                    placeholder="optional"
                    onChange={(e) => update(i, { isin: e.target.value })}
                  />
                )}
              </Field>
              <Field label="Status" className="app-sp-status">
                {(control) => (
                  <Select
                    {...control}
                    value={row.status}
                    onChange={(e) => update(i, { status: e.target.value as EtfStatus })}
                  >
                    <option value="held">gehalten</option>
                    <option value="planned">geplant</option>
                  </Select>
                )}
              </Field>
              <Field
                label="Ziel"
                error={
                  field("targetPermille") ?? (permilles[i] === null ? "0,0 bis 100,0" : undefined)
                }
                className="app-sp-percent"
              >
                {(control) => (
                  <div className="ff-input-wrap">
                    <Input
                      {...control}
                      inputMode="decimal"
                      className="ff-input--amount"
                      aria-label={`Ziel ${label} in Prozent`}
                      value={row.percent}
                      onChange={(e) => update(i, { percent: e.target.value })}
                    />
                    <span className="ff-input-wrap__suffix" aria-hidden="true">
                      %
                    </span>
                  </div>
                )}
              </Field>
              <Field label="Notiz" error={field("note")} className="app-sp-note">
                {(control) => (
                  <Input
                    {...control}
                    value={row.note}
                    maxLength={200}
                    placeholder="optional"
                    onChange={(e) => update(i, { note: e.target.value })}
                  />
                )}
              </Field>
              <Button
                variant="ghost"
                className="app-sp-remove"
                aria-label={`${label} entfernen`}
                onClick={() => {
                  if (
                    row.linked > 0 &&
                    !window.confirm(
                      `„${label}“ entfernen? ${row.linked === 1 ? "1 Position" : `${row.linked} Positionen`} im Depot verknüpft – die Verknüpfung wird beim Speichern gelöst.`,
                    )
                  )
                    return;
                  setRows((current) => current.filter((_, j) => j !== i));
                }}
              >
                <Icon name="trash" />
              </Button>
            </li>
          );
        })}
      </ul>
      <Button block onClick={() => setRows((current) => [...current, newRow()])}>
        <Icon name="plus" className="app-btn-icon" /> ETF hinzufügen
      </Button>
      <div
        role="status"
        className={`app-sp-sum${problem ? " app-sp-sum--problem" : ""}`}
        aria-label="Summe der Anteile"
      >
        <span className="text-body-strong">Summe {formatPermille(sum)}</span>
        {problem && <span className="text-small app-sp-danger">{problem}</span>}
      </div>
      {rows.length > 0 && (
        <ShareBar
          etfs={rows.map((row, i) => ({
            id: i,
            name: row.name.trim() || `ETF ${i + 1}`,
            status: row.status,
            targetPermille: permilles[i] ?? 0,
          }))}
        />
      )}
      {replace.error && !errors["etfs"] && Object.keys(errors).length === 0 && (
        <p className="app-alert" role="alert">
          {errorMessage(replace.error)}
        </p>
      )}
      {errors["etfs"] && (
        <p className="app-alert" role="alert">
          {errors["etfs"]}
        </p>
      )}
      <div className="app-actions app-sp-actions">
        <Button variant="primary" disabled={!canSave} onClick={save}>
          Speichern
        </Button>
        <Button variant="ghost" onClick={onDone}>
          Abbrechen
        </Button>
      </div>
      <p className="text-small ff-muted app-footnote">
        Speichern geht erst bei genau 100,0&nbsp;%. Die Liste wird als Ganzes gespeichert.
      </p>
    </div>
  );
}

export function NoEtfs({ onAdd }: { onAdd: () => void }) {
  return (
    <EmptyState
      title="Noch keine ETFs im Sparplan."
      action={
        <Button variant="primary" onClick={onAdd}>
          ETF hinzufügen
        </Button>
      }
    >
      Lege die ETFs an, die du hältst oder planst, mit ihrem Ziel-Anteil. Der Zinseszins-Rechner
      unten funktioniert auch ohne Liste.
    </EmptyState>
  );
}
