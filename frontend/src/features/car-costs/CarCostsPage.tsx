import { useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import {
  Button,
  EmptyState,
  ErrorState,
  Icon,
  Input,
  LoadingState,
  PageHeader,
  Select,
  Sheet,
} from "../../components";
import { cents, formatCents } from "../../lib/money";
import { readLocal, writeLocal } from "../../lib/storage";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { CarFormView } from "./CarForm";
import { FieldsManager } from "./FieldsManager";
import { ParamsCard } from "./ParamsCard";
import { useCarAction, useCarSettings, useCars, useCustomFields } from "./api";
import {
  BODIES,
  BODY_LABEL,
  CONDITION_LABEL,
  type Car,
  type ColumnDef,
  type ColumnKey,
  type CustomField,
  DEFAULT_COLUMNS,
  DRIVES,
  DRIVE_LABEL,
  type ListView,
  MAX_COMPARED,
  type SortKey,
  TRANSMISSION_LABEL,
  activeFilterCount,
  allColumns,
  carCount,
  carName,
  cheapestId,
  conditionDetail,
  consumptionText,
  customValueText,
  formatEuros,
  formatInteger,
  moveColumn,
  nextSort,
  parseColumns,
  parseView,
  rangeText,
  storageText,
  toggleColumn,
  visibleCars,
  visibleColumns,
  writeView,
  CLEARED_FILTERS,
} from "./model";
import { AcquisitionTag, ESTIMATE_NOTE } from "./parts";

export const COLUMNS_KEY = "ff.carCosts.columns";

type Panel = { type: "create" } | { type: "edit"; car: Car };
type Dialog =
  { type: "fields" } | { type: "actions"; car: Car } | { type: "filters" } | { type: "columns" };

const money = (value: number) => formatCents(cents(value));

/** Cost per km: whole cents, shown in euros ("0,42 €"). */
const perKm = (value: number) => money(value);

/**
 * Autokosten (WP-47): candidates with their full cost per month under the shared comparison parameters, filtered,
 * sorted and with selectable columns (all in the URL, the columns also remembered), up to four picked for the
 * comparison. A pure calculator: nothing here creates bookings.
 */
export function CarCostsPage() {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const view = parseView(params);
  const settings = useCarSettings();
  const fields = useCustomFields();
  const cars = useCars(view.archived);
  const action = useCarAction();
  const [panel, setPanel] = useState<Panel>();
  const [dialog, setDialog] = useState<Dialog>();
  const [selected, setSelected] = useState<number[]>([]);
  const [status, setStatus] = useState<string>();
  const table = useMediaQuery("(min-width: 900px)");
  const wide = useMediaQuery("(min-width: 1200px)");

  const update = (patch: Partial<ListView>) =>
    setParams(writeView(params, { ...view, ...patch }), { replace: true });
  const columns: ColumnKey[] = view.columns ??
    parseColumns(readLocal(COLUMNS_KEY)) ?? [...DEFAULT_COLUMNS];
  const setColumns = (next: ColumnKey[]) => {
    writeLocal(COLUMNS_KEY, next.join(","));
    update({ columns: next });
  };

  // "?edit=<id>" from the comparison opens the form for that car
  const editParam = Number(params.get("edit"));
  const editCar =
    panel === undefined && editParam > 0
      ? cars.data?.find((car) => car.id === editParam)
      : undefined;
  const current: Panel | undefined = panel ?? (editCar && { type: "edit", car: editCar });

  const clearEdit = () => {
    if (!params.has("edit")) return;
    const next = new URLSearchParams(params);
    next.delete("edit");
    setParams(next, { replace: true });
  };
  const done = (message?: string) => {
    setPanel(undefined);
    clearEdit();
    if (message) setStatus(message);
  };
  const add = () => {
    setStatus(undefined);
    clearEdit();
    setPanel({ type: "create" });
  };
  const edit = (car: Car) => {
    setStatus(undefined);
    setDialog(undefined);
    setPanel({ type: "edit", car });
  };
  const report = (message: string) => setStatus(message);
  const toggle = (id: number) =>
    setSelected((ids) =>
      ids.includes(id)
        ? ids.filter((i) => i !== id)
        : ids.length >= MAX_COMPARED
          ? ids
          : [...ids, id],
    );
  const compare = () => navigate(`/autokosten/vergleich?ids=${selected.join(",")}`);

  const actions = {
    duplicate: (car: Car) => {
      setDialog(undefined);
      action.mutate(
        { type: "duplicate", id: car.id },
        {
          onSuccess: () => report(`„${carName(car.data)}“ dupliziert.`),
          onError: (failure) => report(errorMessage(failure)),
        },
      );
    },
    archive: (car: Car) => {
      setDialog(undefined);
      const archived = !car.data.archived;
      setSelected((ids) => ids.filter((i) => i !== car.id));
      action.mutate(
        { type: "update", id: car.id, input: { ...car.data, archived } },
        {
          onSuccess: () =>
            report(
              archived
                ? `„${carName(car.data)}“ archiviert.`
                : `„${carName(car.data)}“ wiederhergestellt.`,
            ),
          onError: (failure) => report(errorMessage(failure)),
        },
      );
    },
    remove: (car: Car) => {
      setDialog(undefined);
      if (
        !window.confirm(`„${carName(car.data)}“ löschen? Das lässt sich nicht rückgängig machen.`)
      ) {
        return;
      }
      setSelected((ids) => ids.filter((i) => i !== car.id));
      action.mutate(
        { type: "delete", id: car.id },
        {
          onSuccess: () => report(`„${carName(car.data)}“ gelöscht.`),
          onError: (failure) => report(errorMessage(failure)),
        },
      );
    },
  };

  const panelTitle = current?.type === "edit" ? carName(current.car.data) : "Auto hinzufügen";
  const makes = [...new Set((cars.data ?? []).map((car) => car.data.make))].sort((a, b) =>
    a.localeCompare(b, "de"),
  );
  const form = current && settings.data && fields.data && (
    <CarFormView
      key={current.type === "edit" ? current.car.id : "new"}
      car={current.type === "edit" ? current.car : undefined}
      settings={settings.data}
      fields={fields.data}
      makes={makes}
      onManageFields={() => setDialog({ type: "fields" })}
      onDone={done}
    />
  );

  const all = cars.data ?? [];
  const shown = visibleCars(all, view);
  const cheapest = cheapestId(shown);
  const filters = activeFilterCount(view);
  const loading = settings.isPending || fields.isPending || cars.isPending;
  const failure = settings.error ?? fields.error ?? cars.error;

  return (
    <>
      <PageHeader
        title="Autokosten"
        context="Kandidaten vergleichen · reiner Rechner, keine Buchungen"
        actions={
          <Button variant="primary" onClick={add}>
            {table ? "Auto hinzufügen" : "+ Auto"}
          </Button>
        }
      />
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}

      <div className="app-split">
        <div className="app-split__main app-cars">
          {loading ? (
            <LoadingState />
          ) : failure ? (
            <ErrorState title="Autokosten nicht geladen">{errorMessage(failure)}</ErrorState>
          ) : (
            <>
              <ParamsCard settings={settings.data!} defaultOpen={table} />
              {table ? (
                <Filters view={view} onChange={update} />
              ) : (
                <div className="app-cars__phone-tools">
                  <Input
                    type="search"
                    aria-label="Suche in Marke, Modell, Händler und Notiz"
                    placeholder="Suchen …"
                    value={view.query}
                    onChange={(event) => update({ query: event.target.value })}
                  />
                  <Button onClick={() => setDialog({ type: "filters" })}>
                    Filter{filters > 0 ? ` (${filters})` : ""}
                  </Button>
                </div>
              )}

              <div className="app-cars__toolbar">
                <span className="text-small ff-muted" aria-live="polite">
                  {carCount(shown.length, all.length)}
                  {view.archived && " · archivierte"}
                </span>
                {filters > 0 && (
                  <Button variant="ghost" onClick={() => update(CLEARED_FILTERS)}>
                    Filter zurücksetzen
                  </Button>
                )}
                <span className="app-cars__toolbar-end">
                  {table && (
                    <Button onClick={() => setDialog({ type: "columns" })}>
                      Spalten ({visibleColumns(columns, fields.data!).length} von{" "}
                      {allColumns(fields.data!).length})
                    </Button>
                  )}
                  {table && (
                    <Button variant="primary" disabled={selected.length === 0} onClick={compare}>
                      Vergleichen ({selected.length})
                    </Button>
                  )}
                </span>
              </div>
              {selected.length >= MAX_COMPARED && (
                <p className="text-small ff-muted app-hint">
                  Vergleich: höchstens {MAX_COMPARED} Autos.
                </p>
              )}

              {all.length === 0 ? (
                view.archived ? (
                  <EmptyState title="Keine archivierten Autos" />
                ) : (
                  <EmptyState
                    title="Noch keine Autos"
                    action={
                      <Button variant="primary" onClick={add}>
                        Auto hinzufügen
                      </Button>
                    }
                  >
                    Trag die Autos ein, die du dir anschaust: Preis, Verbrauch und laufende Kosten.
                    Die Liste rechnet die Vollkosten pro Monat aus.
                  </EmptyState>
                )
              ) : shown.length === 0 ? (
                <EmptyState
                  title="Kein Auto passt zu den Filtern"
                  action={
                    <Button onClick={() => update(CLEARED_FILTERS)}>Filter zurücksetzen</Button>
                  }
                />
              ) : table ? (
                <CarTable
                  cars={shown}
                  columns={visibleColumns(columns, fields.data!)}
                  view={view}
                  cheapest={cheapest}
                  selected={selected}
                  onSort={(key) => update(nextSort(view, key))}
                  onToggle={toggle}
                  onActions={(car) => setDialog({ type: "actions", car })}
                />
              ) : (
                <CarCards
                  cars={shown}
                  cheapest={cheapest}
                  selected={selected}
                  onToggle={toggle}
                  onActions={(car) => setDialog({ type: "actions", car })}
                />
              )}
              {all.length > 0 && (
                <p className="text-small ff-muted app-car-note">{ESTIMATE_NOTE}</p>
              )}
            </>
          )}
        </div>
        {wide && form && (
          <aside className="ff-card app-split__panel app-car-panel" aria-label={panelTitle}>
            <h2 className="ff-card__title">{panelTitle}</h2>
            {form}
          </aside>
        )}
      </div>

      {!table && selected.length > 0 && (
        <div className="app-car-comparebar" role="region" aria-label="Auswahl">
          <span className="text-body-strong">{selected.length} ausgewählt</span>
          <Button variant="ghost" onClick={() => setSelected([])}>
            Leeren
          </Button>
          <Button variant="primary" onClick={compare}>
            Vergleichen
          </Button>
        </div>
      )}

      {!wide && (
        <Sheet open={form !== undefined} onClose={() => done()} title={panelTitle} variant="side">
          {form}
        </Sheet>
      )}
      <Sheet
        open={dialog !== undefined}
        onClose={() => setDialog(undefined)}
        title={
          dialog?.type === "fields"
            ? "Eigene Felder"
            : dialog?.type === "actions"
              ? carName(dialog.car.data)
              : dialog?.type === "filters"
                ? "Filter & Sortierung"
                : "Spalten"
        }
      >
        {dialog?.type === "fields" && fields.data ? (
          <FieldsManager
            fields={fields.data}
            onDone={(message) => {
              setDialog(undefined);
              if (message) setStatus(message);
            }}
          />
        ) : dialog?.type === "actions" ? (
          <div className="app-car-actions">
            <Button block onClick={() => edit(dialog.car)}>
              Bearbeiten
            </Button>
            <Button block onClick={() => actions.duplicate(dialog.car)}>
              Duplizieren
            </Button>
            <Button block onClick={() => actions.archive(dialog.car)}>
              {dialog.car.data.archived ? "Wiederherstellen" : "Archivieren"}
            </Button>
            <Button block variant="danger" onClick={() => actions.remove(dialog.car)}>
              Löschen
            </Button>
          </div>
        ) : dialog?.type === "filters" ? (
          <div className="app-form">
            <Filters view={view} onChange={update} phone />
            <Button variant="primary" onClick={() => setDialog(undefined)}>
              {carCount(shown.length, all.length)} zeigen
            </Button>
          </div>
        ) : dialog?.type === "columns" && fields.data ? (
          <ColumnChooser
            chosen={columns}
            fields={fields.data}
            onChange={setColumns}
            onManageFields={() => setDialog({ type: "fields" })}
          />
        ) : null}
      </Sheet>
    </>
  );
}

// --- filters -----------------------------------------------------------------------------------------------------------

const SORT_OPTIONS: readonly { key: SortKey; label: string }[] = [
  { key: "fullCost", label: "Vollkosten" },
  { key: "fromAccount", label: "vom Konto" },
  { key: "perKm", label: "€/km" },
  { key: "price", label: "Preis" },
  { key: "range", label: "Reichweite" },
  { key: "power", label: "PS" },
  { key: "vehicle", label: "Name" },
];

function euros(text: string): number | undefined {
  const value = text.trim();
  return /^\d{1,9}$/.test(value) ? Number(value) : undefined;
}

function Filters({
  view,
  onChange,
  phone,
}: {
  view: ListView;
  onChange: (patch: Partial<ListView>) => void;
  phone?: boolean;
}) {
  return (
    <div className={phone ? "app-car-filters app-car-filters--sheet" : "app-car-filters"}>
      {!phone && (
        <Input
          type="search"
          aria-label="Suche in Marke, Modell, Händler und Notiz"
          placeholder="Marke, Modell, Händler, Notiz"
          value={view.query}
          onChange={(event) => onChange({ query: event.target.value })}
        />
      )}
      <Select
        aria-label="Antrieb"
        value={view.drive ?? ""}
        onChange={(event) =>
          onChange({ drive: (event.target.value || undefined) as ListView["drive"] })
        }
      >
        <option value="">Alle Antriebe</option>
        {DRIVES.map((drive) => (
          <option key={drive} value={drive}>
            {DRIVE_LABEL[drive]}
          </option>
        ))}
      </Select>
      <Select
        aria-label="Karosserie"
        value={view.body ?? ""}
        onChange={(event) =>
          onChange({ body: (event.target.value || undefined) as ListView["body"] })
        }
      >
        <option value="">Alle Karosserien</option>
        {BODIES.map((body) => (
          <option key={body} value={body}>
            {BODY_LABEL[body]}
          </option>
        ))}
      </Select>
      <Select
        aria-label="Zustand"
        value={view.condition ?? ""}
        onChange={(event) =>
          onChange({ condition: (event.target.value || undefined) as ListView["condition"] })
        }
      >
        <option value="">neu & gebraucht</option>
        <option value="new">neu</option>
        <option value="used">gebraucht</option>
      </Select>
      <Select
        aria-label="Erwerb"
        value={view.acquisition ?? ""}
        onChange={(event) =>
          onChange({ acquisition: (event.target.value || undefined) as ListView["acquisition"] })
        }
      >
        <option value="">Jeder Erwerb</option>
        <option value="standard">Standard</option>
        <option value="own">Eigenes Angebot</option>
      </Select>
      <div className="app-car-filters__range">
        <Input
          inputMode="numeric"
          aria-label="Preis ab (Euro)"
          placeholder="Preis ab €"
          value={view.priceFrom ?? ""}
          onChange={(event) => onChange({ priceFrom: euros(event.target.value) })}
        />
        <span aria-hidden="true">–</span>
        <Input
          inputMode="numeric"
          aria-label="Preis bis (Euro)"
          placeholder="bis €"
          value={view.priceTo ?? ""}
          onChange={(event) => onChange({ priceTo: euros(event.target.value) })}
        />
      </div>
      <Input
        inputMode="numeric"
        aria-label="Vollkosten bis (Euro pro Monat)"
        placeholder="Vollkosten bis €/M"
        value={view.fullCostTo ?? ""}
        onChange={(event) => onChange({ fullCostTo: euros(event.target.value) })}
      />
      <label className="app-check">
        <input
          type="checkbox"
          checked={view.archived}
          onChange={(event) => onChange({ archived: event.target.checked })}
        />
        <span>Archivierte zeigen</span>
      </label>
      {phone && (
        <Select
          aria-label="Sortieren nach"
          value={`${view.sort}:${view.dir}`}
          onChange={(event) => {
            const [sort, dir] = event.target.value.split(":") as [SortKey, "asc" | "desc"];
            onChange({ sort, dir });
          }}
        >
          {SORT_OPTIONS.flatMap(({ key, label }) => [
            <option key={`${key}:asc`} value={`${key}:asc`}>
              Sortieren: {label} aufsteigend
            </option>,
            <option key={`${key}:desc`} value={`${key}:desc`}>
              Sortieren: {label} absteigend
            </option>,
          ])}
        </Select>
      )}
    </div>
  );
}

// --- column chooser ---------------------------------------------------------------------------------------------------

function ColumnChooser({
  chosen,
  fields,
  onChange,
  onManageFields,
}: {
  chosen: readonly ColumnKey[];
  fields: readonly CustomField[];
  onChange: (columns: ColumnKey[]) => void;
  onManageFields: () => void;
}) {
  const all = allColumns(fields);
  const shown = visibleColumns(chosen, fields);
  const hidden = all.filter((column) => !chosen.includes(column.key));
  return (
    <div className="app-form app-car-columns">
      <p className="text-small ff-muted">Fahrzeug steht immer vorn. Die Auswahl wird gemerkt.</p>
      <ul className="app-car-columns__list" aria-label="Gezeigte Spalten">
        {shown.map((column, index) => (
          <li key={column.key} className="app-car-columns__row">
            <label className="app-check">
              <input
                type="checkbox"
                checked
                onChange={() => onChange(toggleColumn(chosen, column.key))}
              />
              <span>{column.label}</span>
            </label>
            <span className="app-car-fields__buttons">
              <Button
                variant="ghost"
                aria-label={`${column.label} nach links`}
                disabled={index === 0}
                onClick={() => onChange(moveColumn(chosen, column.key, -1))}
              >
                <Icon name="up" />
              </Button>
              <Button
                variant="ghost"
                aria-label={`${column.label} nach rechts`}
                disabled={index === shown.length - 1}
                onClick={() => onChange(moveColumn(chosen, column.key, 1))}
              >
                <Icon name="down" />
              </Button>
            </span>
          </li>
        ))}
      </ul>
      {hidden.length > 0 && (
        <ul className="app-car-columns__list" aria-label="Ausgeblendete Spalten">
          {hidden.map((column) => (
            <li key={column.key} className="app-car-columns__row">
              <label className="app-check">
                <input
                  type="checkbox"
                  checked={false}
                  onChange={() => onChange(toggleColumn(chosen, column.key))}
                />
                <span>{column.label}</span>
              </label>
            </li>
          ))}
        </ul>
      )}
      <div className="app-form__actions">
        <Button variant="ghost" onClick={() => onChange([...DEFAULT_COLUMNS])}>
          Standardspalten
        </Button>
        <Button variant="ghost" onClick={onManageFields}>
          Eigene Felder verwalten
        </Button>
      </div>
    </div>
  );
}

// --- table and cards --------------------------------------------------------------------------------------------------

function cell(car: Car, column: ColumnDef, cheapest: boolean) {
  const d = car.data;
  const k = car.keyFigures;
  switch (column.key) {
    case "condition": {
      const detail = conditionDetail(d);
      return (
        <>
          {CONDITION_LABEL[d.condition]}
          {detail && <div className="text-small ff-muted">{detail}</div>}
        </>
      );
    }
    case "drive":
      return DRIVE_LABEL[d.drive];
    case "body":
      return d.body ? BODY_LABEL[d.body] : "–";
    case "transmission":
      return d.transmission ? TRANSMISSION_LABEL[d.transmission] : "–";
    case "price":
      return formatEuros(d.price);
    case "consumption":
      return consumptionText(d);
    case "storage":
      return storageText(d);
    case "range":
      return rangeText(k);
    case "power":
      return d.powerHp !== undefined ? formatInteger(d.powerHp) : "–";
    case "boot":
      return d.bootLiters !== undefined ? `${formatInteger(d.bootLiters)} l` : "–";
    case "mileage":
      return d.mileageKm !== undefined ? `${formatInteger(d.mileageKm)} km` : "–";
    case "acquisition":
      return <AcquisitionTag car={car} />;
    case "fullCost":
      return (
        <>
          <span className={cheapest ? "app-car-cheapest" : "text-body-strong"}>
            {money(k.fullCostPerMonth)}
          </span>
          {cheapest && <div className="text-small app-car-cheapest">günstigster</div>}
        </>
      );
    case "fromAccount":
      return money(k.fromAccountPerMonth);
    case "perKm":
      return perKm(k.costPerKm);
    default:
      return column.field ? customValueText(car, column.field) : "–";
  }
}

function SortHeader({
  label,
  sortKey,
  view,
  numeric,
  onSort,
}: {
  label: string;
  sortKey: SortKey;
  view: ListView;
  numeric: boolean;
  onSort: (key: SortKey) => void;
}) {
  const active = view.sort === sortKey;
  return (
    <th
      scope="col"
      className={numeric ? "num" : undefined}
      aria-sort={active ? (view.dir === "asc" ? "ascending" : "descending") : undefined}
    >
      <button type="button" className="app-car-sort" onClick={() => onSort(sortKey)}>
        {label}
        <span aria-hidden="true" className="app-car-sort__mark">
          {active ? (view.dir === "asc" ? "▲" : "▼") : ""}
        </span>
      </button>
    </th>
  );
}

function CarName({ car }: { car: Car }) {
  const d = car.data;
  return (
    <>
      <span className="text-body-strong">{carName(d)}</span>
      {(d.dealer || d.offerUrl) && (
        <div className="text-small ff-muted">
          {d.dealer}
          {d.dealer && d.offerUrl && " · "}
          {d.offerUrl && (
            <a href={d.offerUrl} target="_blank" rel="noreferrer noopener">
              Angebot
            </a>
          )}
        </div>
      )}
    </>
  );
}

function CarTable({
  cars,
  columns,
  view,
  cheapest,
  selected,
  onSort,
  onToggle,
  onActions,
}: {
  cars: readonly Car[];
  columns: readonly ColumnDef[];
  view: ListView;
  cheapest?: number;
  selected: readonly number[];
  onSort: (key: SortKey) => void;
  onToggle: (id: number) => void;
  onActions: (car: Car) => void;
}) {
  const full = selected.length >= MAX_COMPARED;
  return (
    <div className="ff-table-wrap">
      <table className="ff-table app-car-table">
        <caption className="app-visually-hidden">Autos</caption>
        <thead>
          <tr>
            <th scope="col">
              <span className="app-visually-hidden">Zum Vergleich wählen</span>
            </th>
            <SortHeader
              label="Fahrzeug"
              sortKey="vehicle"
              view={view}
              numeric={false}
              onSort={onSort}
            />
            {columns.map((column) => (
              <SortHeader
                key={column.key}
                label={column.label}
                sortKey={column.key}
                view={view}
                numeric={column.numeric}
                onSort={onSort}
              />
            ))}
            <th scope="col">
              <span className="app-visually-hidden">Aktionen</span>
            </th>
          </tr>
        </thead>
        <tbody>
          {cars.map((car) => {
            const checked = selected.includes(car.id);
            const name = carName(car.data);
            return (
              <tr
                key={car.id}
                className={car.id === cheapest ? "app-car-row--cheapest" : undefined}
              >
                <td>
                  <input
                    type="checkbox"
                    className="app-car-select"
                    aria-label={`${name} vergleichen`}
                    checked={checked}
                    disabled={!checked && full}
                    title={!checked && full ? `höchstens ${MAX_COMPARED}` : undefined}
                    onChange={() => onToggle(car.id)}
                  />
                </td>
                <th scope="row" className="app-th-plain">
                  <CarName car={car} />
                </th>
                {columns.map((column) => (
                  <td key={column.key} className={column.numeric ? "num" : undefined}>
                    {cell(car, column, car.id === cheapest)}
                  </td>
                ))}
                <td>
                  <Button
                    variant="ghost"
                    aria-label={`Aktionen für ${name}`}
                    onClick={() => onActions(car)}
                  >
                    <Icon name="dots" />
                  </Button>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function CarCards({
  cars,
  cheapest,
  selected,
  onToggle,
  onActions,
}: {
  cars: readonly Car[];
  cheapest?: number;
  selected: readonly number[];
  onToggle: (id: number) => void;
  onActions: (car: Car) => void;
}) {
  const full = selected.length >= MAX_COMPARED;
  return (
    <ul className="app-car-cards" aria-label="Autos">
      {cars.map((car) => {
        const d = car.data;
        const k = car.keyFigures;
        const checked = selected.includes(car.id);
        const name = carName(d);
        const best = car.id === cheapest;
        return (
          <li key={car.id} className="ff-card app-car-card">
            <input
              type="checkbox"
              className="app-car-select"
              aria-label={`${name} vergleichen`}
              checked={checked}
              disabled={!checked && full}
              onChange={() => onToggle(car.id)}
            />
            <div className="app-car-card__main">
              <span className="text-body-strong">{name}</span>
              <span className="text-small ff-muted">
                {[d.dealer, DRIVE_LABEL[d.drive], formatEuros(d.price), rangeText(k)]
                  .filter(Boolean)
                  .join(" · ")}
              </span>
              <AcquisitionTag car={car} />
            </div>
            <div className="app-car-card__cost">
              <span className={best ? "app-car-cheapest text-body-strong" : "text-body-strong"}>
                {money(k.fullCostPerMonth)}
              </span>
              {best && <span className="text-small app-car-cheapest">günstigster</span>}
              <span className="text-small ff-muted">Konto {money(k.fromAccountPerMonth)}</span>
            </div>
            <Button
              variant="ghost"
              aria-label={`Aktionen für ${name}`}
              onClick={() => onActions(car)}
            >
              <Icon name="dots" />
            </Button>
          </li>
        );
      })}
    </ul>
  );
}
