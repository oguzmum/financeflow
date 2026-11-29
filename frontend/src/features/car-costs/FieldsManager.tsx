import { useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import { Button, Icon, Input, Select } from "../../components";
import { useSaveFields } from "./api";
import { type CustomField, type CustomFieldInput, MAX_FIELDS } from "./model";

type Row = CustomFieldInput & { key: string; usedBy: number };

/**
 * The custom fields of the car list, edited as a whole (like the savings plan): add, rename, set the unit, reorder,
 * remove. Removing a field with values asks first, with the number of affected cars.
 */
export function FieldsManager({
  fields,
  onDone,
}: {
  fields: readonly CustomField[];
  onDone: (message?: string) => void;
}) {
  const [rows, setRows] = useState<Row[]>(() =>
    fields.map((f) => ({ ...f, key: `id-${f.id}`, unit: f.unit ?? "" })),
  );
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [message, setMessage] = useState<string>();
  const save = useSaveFields();
  const [next, setNext] = useState(0);

  const update = (index: number, patch: Partial<Row>) =>
    setRows((current) => current.map((row, i) => (i === index ? { ...row, ...patch } : row)));
  const remove = (index: number) => {
    const row = rows[index]!;
    if (
      row.usedBy > 0 &&
      !window.confirm(
        `Feld „${row.name}“ löschen? Die Werte bei ${row.usedBy === 1 ? "1 Auto gehen" : `${row.usedBy} Autos gehen`} verloren.`,
      )
    ) {
      return;
    }
    setRows((current) => current.filter((_, i) => i !== index));
  };
  const move = (index: number, delta: -1 | 1) =>
    setRows((current) => {
      const target = index + delta;
      if (target < 0 || target >= current.length) return current;
      const copy = [...current];
      [copy[index], copy[target]] = [copy[target]!, copy[index]!];
      return copy;
    });
  const add = () => {
    setRows((current) => [
      ...current,
      { key: `new-${next}`, name: "", kind: "number", unit: "", usedBy: 0 },
    ]);
    setNext((n) => n + 1);
  };
  const submit = () => {
    const body: CustomFieldInput[] = rows.map((row) => ({
      id: row.id,
      name: row.name,
      kind: row.kind,
      unit: row.unit?.trim() || undefined,
    }));
    save.mutate(body, {
      onSuccess: () => onDone("Eigene Felder gespeichert."),
      onError: (failure) => {
        setErrors(failure instanceof ApiError ? failure.fieldErrors() : {});
        setMessage(errorMessage(failure));
      },
    });
  };

  return (
    <div className="app-form app-car-fields">
      <p className="text-small ff-muted">
        Für Daten, die die festen Felder nicht abdecken, z. B. Anhängelast, Farbe, Garantie. Bis zu{" "}
        {MAX_FIELDS} Felder; jedes kann als Spalte gezeigt werden.
      </p>
      {rows.length === 0 && <p className="ff-muted">Noch keine eigenen Felder.</p>}
      <ul className="app-car-fields__list">
        {rows.map((row, index) => {
          const nameError = errors[`fields[${index}].name`] ?? errors[`fields[${index}].kind`];
          return (
            <li key={row.key} className="app-car-fields__row">
              <Input
                aria-label={`Name von Feld ${index + 1}`}
                value={row.name}
                maxLength={30}
                aria-invalid={nameError ? true : undefined}
                onChange={(event) => update(index, { name: event.target.value })}
              />
              <Select
                aria-label={`Typ von Feld ${index + 1}`}
                value={row.kind}
                disabled={row.id !== undefined}
                onChange={(event) => update(index, { kind: event.target.value as Row["kind"] })}
              >
                <option value="number">Zahl</option>
                <option value="text">Text</option>
              </Select>
              <Input
                aria-label={`Einheit von Feld ${index + 1}`}
                placeholder="Einheit"
                value={row.unit ?? ""}
                maxLength={10}
                disabled={row.kind === "text"}
                onChange={(event) => update(index, { unit: event.target.value })}
              />
              <span className="app-car-fields__buttons">
                <Button
                  variant="ghost"
                  aria-label={`Feld ${index + 1} nach oben`}
                  disabled={index === 0}
                  onClick={() => move(index, -1)}
                >
                  <Icon name="up" />
                </Button>
                <Button
                  variant="ghost"
                  aria-label={`Feld ${index + 1} nach unten`}
                  disabled={index === rows.length - 1}
                  onClick={() => move(index, 1)}
                >
                  <Icon name="down" />
                </Button>
                <Button
                  variant="ghost"
                  aria-label={`Feld ${row.name || index + 1} entfernen`}
                  onClick={() => remove(index)}
                >
                  <Icon name="trash" />
                </Button>
              </span>
              {row.usedBy > 0 && (
                <span className="text-small ff-muted app-car-fields__used">
                  bei {row.usedBy === 1 ? "1 Auto" : `${row.usedBy} Autos`} ausgefüllt
                </span>
              )}
              {nameError && (
                <span className="text-small app-car-fields__error" role="alert">
                  {nameError}
                </span>
              )}
            </li>
          );
        })}
      </ul>
      <Button variant="ghost" onClick={add} disabled={rows.length >= MAX_FIELDS}>
        + Feld hinzufügen
      </Button>
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions">
        <Button variant="primary" onClick={submit} disabled={save.isPending}>
          Felder speichern
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </div>
  );
}
