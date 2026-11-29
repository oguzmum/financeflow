import { type FormEvent, useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import { Button, Field, Icon, Input, Select } from "../../components";
import { useSavingsPlan } from "../savings-plan/api";
import { useReplacePositions } from "./api";
import type { HoldingPosition, HoldingPositionInput } from "./model";

type Row = {
  key: string;
  id?: number;
  name: string;
  isin: string;
  etf: string;
  archived: boolean;
};

let nextKey = 0;
const newKey = () => `p${++nextKey}`;

const rowOf = (p: HoldingPosition): Row => ({
  key: newKey(),
  id: p.id,
  name: p.name,
  isin: p.isin ?? "",
  etf: p.savingsPlanEtfId === undefined ? "" : String(p.savingsPlanEtfId),
  archived: p.archived,
});

type Props = {
  accountId: number;
  positions: readonly HoldingPosition[];
  onDone: (message?: string) => void;
};

/**
 * Positionen bearbeiten (WP-49): name, ISIN, link to a savings plan ETF, archived and order. A position that has values
 * in a valuation can only be archived; the server says so when one is removed.
 */
export function PositionsEditor({ accountId, positions, onDone }: Props) {
  const plan = useSavingsPlan();
  const replace = useReplacePositions(accountId);
  const [rows, setRows] = useState<Row[]>(() => positions.map(rowOf));
  const errors = replace.error instanceof ApiError ? replace.error.fieldErrors() : {};
  const general =
    replace.error && Object.keys(errors).length === 0 ? errorMessage(replace.error) : undefined;
  const etfs = plan.data?.etfs ?? [];

  const update = (key: string, patch: Partial<Row>) =>
    setRows((current) => current.map((r) => (r.key === key ? { ...r, ...patch } : r)));
  const move = (index: number, by: number) =>
    setRows((current) => {
      const next = [...current];
      const [row] = next.splice(index, 1);
      next.splice(index + by, 0, row!);
      return next;
    });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (replace.isPending) return;
    const body: HoldingPositionInput[] = rows.map((r) => ({
      ...(r.id !== undefined ? { id: r.id } : {}),
      name: r.name.trim(),
      ...(r.isin.trim() ? { isin: r.isin.trim() } : {}),
      ...(r.etf ? { savingsPlanEtfId: Number(r.etf) } : {}),
      archived: r.archived,
    }));
    replace.mutate(body, { onSuccess: () => onDone("Positionen gespeichert.") });
  }

  return (
    <form className="app-form app-pf-form" noValidate onSubmit={submit}>
      {rows.length === 0 && (
        <p className="text-small ff-muted app-hint">Noch keine Positionen in diesem Depot.</p>
      )}
      {rows.map((row, i) => {
        const field = (name: string) => errors[`positions[${i}].${name}`];
        const label = row.name.trim() || `Position ${i + 1}`;
        return (
          <fieldset key={row.key} className="app-pf-line app-pf-position">
            <legend className="text-label ff-muted">{label}</legend>
            <Field label="Name" error={field("name") ?? field("id")}>
              {(control) => (
                <Input
                  {...control}
                  value={row.name}
                  maxLength={60}
                  onChange={(event) => update(row.key, { name: event.target.value })}
                />
              )}
            </Field>
            <Field label="ISIN (optional)" error={field("isin")}>
              {(control) => (
                <Input
                  {...control}
                  value={row.isin}
                  maxLength={12}
                  onChange={(event) => update(row.key, { isin: event.target.value.toUpperCase() })}
                />
              )}
            </Field>
            <Field label="Sparplan-ETF" error={field("savingsPlanEtfId")}>
              {(control) => (
                <Select
                  {...control}
                  value={row.etf}
                  onChange={(event) => update(row.key, { etf: event.target.value })}
                >
                  <option value="">nicht verknüpft</option>
                  {etfs.map((etf) => (
                    <option key={etf.id} value={String(etf.id)}>
                      {etf.name}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
            <label className="app-pf-check">
              <input
                type="checkbox"
                checked={row.archived}
                onChange={(event) => update(row.key, { archived: event.target.checked })}
              />{" "}
              Archiviert (nicht mehr im Depot, bleibt in alten Stichtagen)
            </label>
            <div className="app-pf-position__tools">
              <Button
                variant="ghost"
                aria-label={`„${label}“ nach oben`}
                disabled={i === 0}
                onClick={() => move(i, -1)}
              >
                <Icon name="up" />
              </Button>
              <Button
                variant="ghost"
                aria-label={`„${label}“ nach unten`}
                disabled={i === rows.length - 1}
                onClick={() => move(i, 1)}
              >
                <Icon name="down" />
              </Button>
              <Button
                variant="ghost"
                aria-label={`„${label}“ löschen`}
                onClick={() => setRows((current) => current.filter((r) => r.key !== row.key))}
              >
                <Icon name="trash" />
              </Button>
            </div>
          </fieldset>
        );
      })}
      <Button
        variant="ghost"
        onClick={() =>
          setRows((current) => [
            ...current,
            { key: newKey(), name: "", isin: "", etf: "", archived: false },
          ])
        }
      >
        <Icon name="plus" className="app-btn-icon" /> Position hinzufügen
      </Button>
      {(errors.positions || general) && (
        <div className="app-alert" role="alert">
          {errors.positions ?? general}
        </div>
      )}
      <div className="app-form__actions">
        <Button type="submit" variant="primary" disabled={replace.isPending}>
          Positionen speichern
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}
