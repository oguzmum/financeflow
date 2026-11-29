/**
 * Car cost calculator (WP-47, FR-CAR-1…3): labels, the list's columns, sorting and filters (all in the URL), the form
 * and its conversion to the API input. Every cost figure is computed by the server; nothing here calculates money.
 */
import type { components } from "../../api/schema";
import { type Cents, cents, formatCents, parseAmountInput } from "../../lib/money";

type S = components["schemas"];
export type Car = S["CarCandidate"];
export type CarInput = S["CarCandidateInput"];
export type CarAcquisition = S["CarAcquisition"];
export type AcquisitionKind = S["CarAcquisitionKind"];
export type Drive = S["CarDrive"];
export type Body = S["CarBody"];
export type Condition = S["CarCondition"];
export type Transmission = S["CarTransmission"];
export type CarSettings = S["CarCostSettings"];
export type CustomField = S["CarCustomField"];
export type CustomFieldInput = S["CarCustomFieldInput"];
export type KeyFigures = S["CarKeyFigures"];
export type CostDetails = S["CarCostDetails"];
export type BreakdownLine = S["CarBreakdownLine"];
export type BreakdownKind = S["CarBreakdownKind"];
export type OneOff = S["CarOneOff"];
export type Comparison = S["CarComparison"];
export type CostPreview = S["CarCostPreview"];

export const MAX_COMPARED = 4;
export const MAX_COST_ITEMS = 10;
export const MAX_FIELDS = 20;

const NBSP = String.fromCharCode(0xa0);

export const DRIVE_LABEL: Record<Drive, string> = {
  combustion: "Verbrenner",
  electric: "Elektro",
  plugin_hybrid: "Plug-in",
};
export const DRIVES: readonly Drive[] = ["combustion", "electric", "plugin_hybrid"];

export const BODY_LABEL: Record<Body, string> = {
  small: "Kleinwagen",
  compact: "Kompakt",
  sedan: "Limousine",
  estate: "Kombi",
  suv: "SUV",
  van: "Van",
  coupe: "Coupé",
  convertible: "Cabrio",
  other: "Sonstige",
};
export const BODIES = Object.keys(BODY_LABEL) as Body[];

export const CONDITION_LABEL: Record<Condition, string> = { new: "neu", used: "gebraucht" };
export const TRANSMISSION_LABEL: Record<Transmission, string> = {
  manual: "Schaltung",
  automatic: "Automatik",
};

export const ACQUISITION_LABEL: Record<AcquisitionKind, string> = {
  standard: "Standard",
  cash: "Bar",
  financing: "Finanzierung",
  leasing: "Leasing",
};
export const ACQUISITIONS: readonly AcquisitionKind[] = [
  "standard",
  "cash",
  "financing",
  "leasing",
];

/** Stacked bar colors (chart palette), the same order everywhere: capital costs, interest, running costs, energy. */
export const BREAKDOWN_COLOR: Record<BreakdownKind, string> = {
  loss_in_value: "var(--accent)",
  leasing: "var(--accent)",
  interest: "var(--expense)",
  opportunity: "color-mix(in srgb, var(--expense) 45%, var(--surface))",
  insurance: "var(--transfer)",
  tax: "color-mix(in srgb, var(--transfer) 70%, var(--surface))",
  maintenance: "color-mix(in srgb, var(--transfer) 45%, var(--surface))",
  energy: "var(--correction)",
  extra: "var(--variable)",
};

/** "make model variant" */
export function carName(data: Pick<CarInput, "make" | "model" | "variant">): string {
  return [data.make, data.model, data.variant].filter(Boolean).join(" ");
}

// --- number formatting -----------------------------------------------------------------------------------------------

const decimal = (digits: number) =>
  new Intl.NumberFormat("de-DE", { minimumFractionDigits: digits, maximumFractionDigits: digits });
const INTEGER = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 0 });

/** `1.8` → `"1,8"` with exactly `digits` decimals. */
export function formatDecimal(value: number, digits: number): string {
  return decimal(digits).format(value);
}

export function formatInteger(value: number): string {
  return INTEGER.format(value);
}

/** ‰ as % with one decimal: `200` → `"20,0"`. */
export function permilleText(permille: number): string {
  return formatDecimal(permille / 10, 1);
}

/** ‰ shown as `20 %` or `20,5 %`. */
export function permilleShort(permille: number): string {
  return `${new Intl.NumberFormat("de-DE", { maximumFractionDigits: 1 }).format(permille / 10)}${NBSP}%`;
}

/** Whole euros: `2499000` → `"24.990 €"`. */
export function formatEuros(value: number): string {
  return `${INTEGER.format(Math.round(value / 100))}${NBSP}€`;
}

/** Amount for an input field: `3800000` → `"38.000,00"`. */
export function centsToInput(value: number | undefined): string {
  if (value === undefined) return "";
  return formatCents(cents(value)).replace(/\s*€$/, "");
}

/**
 * A typed-in decimal with at most `digits` decimals (`"6,5"`, `"6.5"`, `"17"`) → number, `null` otherwise. No thousands
 * separators: prices like `1,800 €/l` would be ambiguous.
 */
export function parseDecimal(text: string, digits: number): number | null {
  const match = /^(\d{1,9})(?:[.,](\d+))?$/.exec(text.trim());
  if (!match || (match[2] ?? "").length > digits) return null;
  return Number(`${match[1]}.${match[2] ?? "0"}`);
}

/** A typed-in whole number, thousands dots allowed (`"15.000"`) → number, `null` otherwise. */
export function parseInteger(text: string): number | null {
  const trimmed = text.trim();
  if (!/^(\d{1,3}(\.\d{3})+|\d{1,9})$/.test(trimmed)) return null;
  return Number(trimmed.replaceAll(".", ""));
}

/** `"20,5"` → `205` ‰; `null` if not a % with at most one decimal. */
export function parsePermille(text: string): number | null {
  const value = parseDecimal(text, 1);
  return value === null ? null : Math.round(value * 10);
}

/** An amount ≥ 0 (`"0"` allowed) in cents, `null` if malformed. */
export function parseNonNegative(text: string): Cents | null {
  const trimmed = text.trim().replace(/\s*€$/, "");
  if (/^0+(,0{1,2})?$/.test(trimmed)) return cents(0);
  return parseAmountInput(trimmed);
}

// --- texts of a car ----------------------------------------------------------------------------------------------------

/** `2023-04` → `04/2023` */
export function monthYear(value: string): string {
  return `${value.slice(5, 7)}/${value.slice(0, 4)}`;
}

/** "6,5 l", "16,5 kWh", "5,5 l + 18,0 kWh" */
export function consumptionText(data: CarInput, unit = false): string {
  const fuel =
    data.fuelConsumption !== undefined
      ? `${formatDecimal(data.fuelConsumption, 1)}${NBSP}l${unit ? "/100 km" : ""}`
      : undefined;
  const electric =
    data.electricConsumption !== undefined
      ? `${formatDecimal(data.electricConsumption, 1)}${NBSP}kWh${unit ? "/100 km" : ""}`
      : undefined;
  if (data.drive === "combustion") return fuel ?? "–";
  if (data.drive === "electric") return electric ?? "–";
  return [fuel, electric].filter(Boolean).join(" + ") || "–";
}

/** "50 l", "58 kWh", "45 l + 19 kWh", or "–" */
export function storageText(data: CarInput): string {
  const tank = data.tankLiters !== undefined ? `${data.tankLiters}${NBSP}l` : undefined;
  const battery =
    data.batteryKwh !== undefined
      ? `${new Intl.NumberFormat("de-DE", { maximumFractionDigits: 1 }).format(data.batteryKwh)}${NBSP}kWh`
      : undefined;
  return [tank, battery].filter(Boolean).join(" + ") || "–";
}

/** "769 km", "95 + 642 km" (electric first), or "–" */
export function rangeText(k: KeyFigures): string {
  const parts = [k.rangeElectricKm, k.rangeFuelKm].filter((v): v is number => v !== undefined);
  return parts.length === 0 ? "–" : `${parts.map(formatInteger).join(" + ")}${NBSP}km`;
}

export function totalRange(k: KeyFigures): number | undefined {
  if (k.rangeElectricKm === undefined && k.rangeFuelKm === undefined) return undefined;
  return (k.rangeElectricKm ?? 0) + (k.rangeFuelKm ?? 0);
}

/** "Standard" or "Eigenes Angebot: Finanzierung" */
export function acquisitionText(car: Car): string {
  return car.keyFigures.standard
    ? "Standard"
    : `Eigenes Angebot: ${ACQUISITION_LABEL[car.data.acquisition.kind]}`;
}

/** "neu" or "gebraucht · EZ 03/2023 · 28.000 km" parts */
export function conditionDetail(data: CarInput): string | undefined {
  if (data.condition !== "used") return undefined;
  return (
    [
      data.firstRegistration && `EZ ${monthYear(data.firstRegistration)}`,
      data.mileageKm !== undefined && `${formatInteger(data.mileageKm)}${NBSP}km`,
    ]
      .filter(Boolean)
      .join(" · ") || undefined
  );
}

export function customValueText(car: Car, field: CustomField): string {
  const value = car.data.customValues?.find((v) => v.fieldId === field.id);
  if (!value) return "–";
  if (value.numberValue !== undefined) {
    const number = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 2 }).format(
      value.numberValue,
    );
    return field.unit ? `${number}${NBSP}${field.unit}` : number;
  }
  return value.textValue ?? "–";
}

/** One line of the comparison settings: "15.000 km/J · 72 Monate · 1,800 €/l · 0,350 €/kWh · 2,00 %". */
export function settingsSummary(s: CarSettings): string {
  return [
    `${formatInteger(s.kmPerYear)} km/J`,
    `${s.holdingMonths} Monate`,
    `${formatDecimal(s.fuelPrice, 3)} €/l`,
    `${formatDecimal(s.electricityPrice, 3)} €/kWh`,
    `${formatDecimal(s.opportunityRate, 2)}${NBSP}%`,
  ].join(" · ");
}

/** The standard purchase as text: "Finanzierung 20 % an, 3,990 %, 48 M, 35 % Schlussrate, Restwert 40 %". */
export function standardSummary(s: CarSettings): string {
  const resale = `Restwert ${permilleShort(s.defaultResalePermille)}`;
  if (s.defaultAcquisition === "cash") return `Bar, ${resale}`;
  const balloon =
    s.defaultBalloonPermille === 0
      ? "ohne Schlussrate"
      : `${permilleShort(s.defaultBalloonPermille)} Schlussrate`;
  return `Finanzierung ${permilleShort(s.defaultDownPaymentPermille)} an, ${formatDecimal(s.defaultInterestRate, 3)}${NBSP}%, ${s.defaultTermMonths}${NBSP}M, ${balloon}, ${resale}`;
}

/** "Schlussrate im 48. Monat", "Mehrkilometer am Ende", "Anzahlung" */
export function oneOffText(oneOff: OneOff, months: number): string {
  if (oneOff.kind === "balloon") return `${oneOff.label} im ${oneOff.month}. Monat`;
  if (oneOff.kind === "excess_km") return `${oneOff.label} am Ende (${months}. Monat)`;
  if (oneOff.kind === "purchase") return `${oneOff.label} bei Kauf`;
  return oneOff.label;
}

// --- columns -----------------------------------------------------------------------------------------------------------

export type FixedColumn =
  | "condition"
  | "drive"
  | "body"
  | "transmission"
  | "price"
  | "consumption"
  | "storage"
  | "range"
  | "power"
  | "boot"
  | "mileage"
  | "acquisition"
  | "fullCost"
  | "fromAccount"
  | "perKm";

/** A fixed column or a custom field (`f<id>`). "Fahrzeug" is always shown first and isn't a choice. */
export type ColumnKey = FixedColumn | `f${number}`;
export type SortKey = ColumnKey | "vehicle";

export const FIXED_COLUMNS: readonly { key: FixedColumn; label: string; numeric: boolean }[] = [
  { key: "condition", label: "Zustand", numeric: false },
  { key: "drive", label: "Antrieb", numeric: false },
  { key: "body", label: "Karosserie", numeric: false },
  { key: "transmission", label: "Getriebe", numeric: false },
  { key: "price", label: "Preis", numeric: true },
  { key: "consumption", label: "Verbrauch", numeric: true },
  { key: "storage", label: "Tank / Akku", numeric: true },
  { key: "range", label: "Reichweite", numeric: true },
  { key: "power", label: "PS", numeric: true },
  { key: "boot", label: "Kofferraum", numeric: true },
  { key: "mileage", label: "km-Stand", numeric: true },
  { key: "acquisition", label: "Erwerb", numeric: false },
  { key: "fullCost", label: "Vollkosten / Monat", numeric: true },
  { key: "fromAccount", label: "vom Konto", numeric: true },
  { key: "perKm", label: "€/km", numeric: true },
];

export const DEFAULT_COLUMNS: readonly ColumnKey[] = [
  "condition",
  "drive",
  "price",
  "consumption",
  "storage",
  "range",
  "power",
  "acquisition",
  "fullCost",
  "fromAccount",
  "perKm",
];

export function fieldColumn(field: Pick<CustomField, "id">): ColumnKey {
  return `f${field.id}`;
}

export type ColumnDef = { key: ColumnKey; label: string; numeric: boolean; field?: CustomField };

/** Every column that can be shown: the fixed ones, then one per custom field. */
export function allColumns(fields: readonly CustomField[]): ColumnDef[] {
  return [
    ...FIXED_COLUMNS,
    ...fields.map((field) => ({
      key: fieldColumn(field),
      label: field.unit ? `${field.name} (${field.unit})` : field.name,
      numeric: field.kind === "number",
      field,
    })),
  ];
}

/** The chosen columns in their order, without unknown ones (a deleted custom field). */
export function visibleColumns(chosen: readonly ColumnKey[], fields: readonly CustomField[]) {
  const all = allColumns(fields);
  return chosen
    .map((key) => all.find((c) => c.key === key))
    .filter((c): c is ColumnDef => c !== undefined);
}

/** Moves `key` one place up (-1) or down (+1) in the chosen order. */
export function moveColumn(
  chosen: readonly ColumnKey[],
  key: ColumnKey,
  delta: -1 | 1,
): ColumnKey[] {
  const result = [...chosen];
  const index = result.indexOf(key);
  const target = index + delta;
  if (index < 0 || target < 0 || target >= result.length) return result;
  [result[index], result[target]] = [result[target]!, result[index]!];
  return result;
}

/** Shows or hides a column; a newly shown one goes to the end. */
export function toggleColumn(chosen: readonly ColumnKey[], key: ColumnKey): ColumnKey[] {
  return chosen.includes(key) ? chosen.filter((k) => k !== key) : [...chosen, key];
}

// --- sorting -----------------------------------------------------------------------------------------------------------

type SortValue = number | string | undefined;

export function sortValue(car: Car, key: SortKey): SortValue {
  const d = car.data;
  const k = car.keyFigures;
  switch (key) {
    case "vehicle":
      return carName(d).toLowerCase();
    case "condition":
      return CONDITION_LABEL[d.condition];
    case "drive":
      return DRIVE_LABEL[d.drive];
    case "body":
      return d.body && BODY_LABEL[d.body];
    case "transmission":
      return d.transmission && TRANSMISSION_LABEL[d.transmission];
    case "price":
      return d.price;
    case "consumption":
      return d.fuelConsumption ?? d.electricConsumption;
    case "storage":
      return d.tankLiters ?? d.batteryKwh;
    case "range":
      return totalRange(k);
    case "power":
      return d.powerHp;
    case "boot":
      return d.bootLiters;
    case "mileage":
      return d.mileageKm;
    case "acquisition":
      return acquisitionText(car);
    case "fullCost":
      return k.fullCostPerMonth;
    case "fromAccount":
      return k.fromAccountPerMonth;
    case "perKm":
      return k.costPerKm;
    default: {
      const id = Number(key.slice(1));
      const value = d.customValues?.find((v) => v.fieldId === id);
      return value?.numberValue ?? value?.textValue?.toLowerCase();
    }
  }
}

/** Sorted copy; cars without a value come last in either direction, ties by name. */
export function sortCars(cars: readonly Car[], key: SortKey, dir: "asc" | "desc"): Car[] {
  const sign = dir === "asc" ? 1 : -1;
  return [...cars].sort((a, b) => {
    const va = sortValue(a, key);
    const vb = sortValue(b, key);
    if (va === undefined && vb === undefined)
      return carName(a.data).localeCompare(carName(b.data), "de");
    if (va === undefined) return 1;
    if (vb === undefined) return -1;
    const order =
      typeof va === "number" && typeof vb === "number"
        ? va - vb
        : String(va).localeCompare(String(vb), "de");
    return order !== 0 ? sign * order : carName(a.data).localeCompare(carName(b.data), "de");
  });
}

// --- the list's view in the URL ----------------------------------------------------------------------------------------

export type ListView = {
  query: string;
  drive?: Drive;
  body?: Body;
  condition?: Condition;
  /** `standard` = the standard purchase, `own` = an own dealer offer */
  acquisition?: "standard" | "own";
  /** whole euros */
  priceFrom?: number;
  priceTo?: number;
  fullCostTo?: number;
  archived: boolean;
  sort: SortKey;
  dir: "asc" | "desc";
  /** absent = not in the URL (then the remembered or default columns) */
  columns?: ColumnKey[];
};

export const DEFAULT_VIEW: ListView = { query: "", archived: false, sort: "fullCost", dir: "asc" };

const isColumnKey = (value: string): value is ColumnKey =>
  FIXED_COLUMNS.some((c) => c.key === value) || /^f\d+$/.test(value);

export function parseColumns(text: string | null): ColumnKey[] | undefined {
  if (text === null) return undefined;
  return text.split(",").filter(isColumnKey);
}

function oneOf<T extends string>(value: string | null, options: readonly T[]): T | undefined {
  return options.find((option) => option === value);
}

function wholeNumber(value: string | null): number | undefined {
  if (value === null || !/^\d{1,9}$/.test(value)) return undefined;
  return Number(value);
}

export function parseView(params: URLSearchParams): ListView {
  const sort = params.get("sort");
  return {
    query: params.get("q") ?? "",
    drive: oneOf(params.get("drive"), DRIVES),
    body: oneOf(params.get("body"), BODIES),
    condition: oneOf(params.get("cond"), ["new", "used"] as const),
    acquisition: oneOf(params.get("acq"), ["standard", "own"] as const),
    priceFrom: wholeNumber(params.get("pmin")),
    priceTo: wholeNumber(params.get("pmax")),
    fullCostTo: wholeNumber(params.get("fmax")),
    archived: params.get("arch") === "1",
    sort: sort !== null && (sort === "vehicle" || isColumnKey(sort)) ? sort : DEFAULT_VIEW.sort,
    dir: params.get("dir") === "desc" ? "desc" : "asc",
    columns: parseColumns(params.get("cols")),
  };
}

/** The view as URL parameters; defaults are left out, other parameters are kept. */
export function writeView(params: URLSearchParams, view: ListView): URLSearchParams {
  const next = new URLSearchParams(params);
  const set = (key: string, value: string | number | undefined, fallback?: string) => {
    if (value === undefined || value === "" || String(value) === fallback) next.delete(key);
    else next.set(key, String(value));
  };
  set("q", view.query.trim());
  set("drive", view.drive);
  set("body", view.body);
  set("cond", view.condition);
  set("acq", view.acquisition);
  set("pmin", view.priceFrom);
  set("pmax", view.priceTo);
  set("fmax", view.fullCostTo);
  set("arch", view.archived ? "1" : undefined);
  set("sort", view.sort, DEFAULT_VIEW.sort);
  set("dir", view.dir, DEFAULT_VIEW.dir);
  set("cols", view.columns?.join(","));
  return next;
}

/** Clicking a header: sort by it ascending, again: the other way round. */
export function nextSort(view: ListView, key: SortKey): Pick<ListView, "sort" | "dir"> {
  if (view.sort === key) return { sort: key, dir: view.dir === "asc" ? "desc" : "asc" };
  return { sort: key, dir: "asc" };
}

export function activeFilterCount(view: ListView): number {
  return [
    view.query.trim() !== "",
    view.drive,
    view.body,
    view.condition,
    view.acquisition,
    view.priceFrom !== undefined || view.priceTo !== undefined,
    view.fullCostTo,
  ].filter(Boolean).length;
}

export const CLEARED_FILTERS: Partial<ListView> = {
  query: "",
  drive: undefined,
  body: undefined,
  condition: undefined,
  acquisition: undefined,
  priceFrom: undefined,
  priceTo: undefined,
  fullCostTo: undefined,
};

export function matches(car: Car, view: ListView): boolean {
  const d = car.data;
  const query = view.query.trim().toLowerCase();
  if (query) {
    const text = [d.make, d.model, d.variant, d.dealer, d.note]
      .filter(Boolean)
      .join(" ")
      .toLowerCase();
    if (!query.split(/\s+/).every((word) => text.includes(word))) return false;
  }
  if (view.drive && d.drive !== view.drive) return false;
  if (view.body && d.body !== view.body) return false;
  if (view.condition && d.condition !== view.condition) return false;
  if (view.acquisition === "standard" && !car.keyFigures.standard) return false;
  if (view.acquisition === "own" && car.keyFigures.standard) return false;
  if (view.priceFrom !== undefined && d.price < view.priceFrom * 100) return false;
  if (view.priceTo !== undefined && d.price > view.priceTo * 100) return false;
  if (view.fullCostTo !== undefined && car.keyFigures.fullCostPerMonth > view.fullCostTo * 100)
    return false;
  return true;
}

export function visibleCars(cars: readonly Car[], view: ListView): Car[] {
  return sortCars(
    cars.filter((car) => matches(car, view)),
    view.sort,
    view.dir,
  );
}

/** The id of the car with the lowest full cost per month among `cars` (first on a tie). */
export function cheapestId(cars: readonly Car[]): number | undefined {
  let best: Car | undefined;
  for (const car of cars) {
    if (!best || car.keyFigures.fullCostPerMonth < best.keyFigures.fullCostPerMonth) best = car;
  }
  return best?.id;
}

export function carCount(shown: number, total: number): string {
  return shown === total
    ? `${total} ${total === 1 ? "Auto" : "Autos"}`
    : `${shown} von ${total} ${total === 1 ? "Auto" : "Autos"}`;
}

// --- comparison ----------------------------------------------------------------------------------------------------------

/** Indexes of the best value in a row, or none if it isn't clear (fewer than 2 values, all equal). */
export function bestIndexes(
  values: readonly (number | undefined)[],
  better: "low" | "high",
): number[] {
  const present = values.filter((v): v is number => v !== undefined);
  if (present.length < 2 || present.every((v) => v === present[0])) return [];
  const best = better === "low" ? Math.min(...present) : Math.max(...present);
  return values.flatMap((v, i) => (v === best ? [i] : []));
}

export type BreakdownRow = { key: string; label: string; amounts: (number | undefined)[] };

const ROW_ORDER: readonly BreakdownKind[] = [
  "loss_in_value",
  "interest",
  "opportunity",
  "insurance",
  "tax",
  "maintenance",
  "energy",
];

/**
 * The breakdown lines of several cars as rows: Wertverlust and Leasing share one row, then the fixed cost types, then
 * every extra line by name in the order first seen. A car without the line has `undefined`.
 */
export function breakdownRows(details: readonly CostDetails[]): BreakdownRow[] {
  const rows: BreakdownRow[] = [];
  const keyOf = (line: BreakdownLine) =>
    line.kind === "extra"
      ? `extra:${line.label}`
      : line.kind === "leasing"
        ? "loss_in_value"
        : line.kind;
  const labelOf = (key: string, line: BreakdownLine) =>
    key === "loss_in_value" ? "Wertverlust / Leasing" : line.label;
  for (const kind of ROW_ORDER) {
    const amounts = details.map((d) => d.breakdown.find((line) => keyOf(line) === kind)?.amount);
    const sample = details.flatMap((d) => d.breakdown).find((line) => keyOf(line) === kind);
    if (sample) rows.push({ key: kind, label: labelOf(kind, sample), amounts });
  }
  const extras: string[] = [];
  for (const d of details) {
    for (const line of d.breakdown) {
      if (line.kind === "extra" && !extras.includes(line.label)) extras.push(line.label);
    }
  }
  for (const label of extras) {
    rows.push({
      key: `extra:${label}`,
      label,
      amounts: details.map(
        (d) => d.breakdown.find((l) => l.kind === "extra" && l.label === label)?.amount,
      ),
    });
  }
  return rows;
}

/** "Wertverlust 56 %, Zinsen 9 %, …" for the stacked bar's accessible name. */
export function breakdownLabel(lines: readonly BreakdownLine[]): string {
  const total = lines.reduce((sum, line) => sum + line.amount, 0);
  if (total <= 0) return "keine Kosten";
  return lines
    .filter((line) => line.amount > 0)
    .map((line) => `${line.label} ${Math.round((line.amount / total) * 100)} %`)
    .join(", ");
}

// --- the form ------------------------------------------------------------------------------------------------------------

export type CostItemForm = { name: string; amount: string };

export type CarForm = {
  make: string;
  model: string;
  variant: string;
  dealer: string;
  offerUrl: string;
  condition: Condition;
  /** MM/JJJJ */
  firstRegistration: string;
  mileageKm: string;
  archived: boolean;
  note: string;
  powerHp: string;
  transmission: Transmission | "";
  body: Body | "";
  tankLiters: string;
  batteryKwh: string;
  bootLiters: string;
  price: string;
  drive: Drive;
  fuelConsumption: string;
  electricConsumption: string;
  electricShare: string;
  insurance: string;
  tax: string;
  maintenance: string;
  acquisition: AcquisitionKind;
  resaleValue: string;
  downPayment: string;
  interestRate: string;
  termMonths: string;
  balloon: string;
  /** "" = the computed annuity */
  installmentOverride: string;
  specialPayment: string;
  monthlyRate: string;
  leasingTerm: string;
  kmLimit: string;
  excessKmPrice: string;
  fees: string;
  costItems: CostItemForm[];
  /** by field id */
  custom: Record<number, string>;
};

export type CarErrors = Partial<Record<string, string>>;

export function emptyCarForm(): CarForm {
  return {
    make: "",
    model: "",
    variant: "",
    dealer: "",
    offerUrl: "",
    condition: "new",
    firstRegistration: "",
    mileageKm: "",
    archived: false,
    note: "",
    powerHp: "",
    transmission: "",
    body: "",
    tankLiters: "",
    batteryKwh: "",
    bootLiters: "",
    price: "",
    drive: "combustion",
    fuelConsumption: "",
    electricConsumption: "",
    electricShare: "",
    insurance: "",
    tax: "",
    maintenance: "",
    acquisition: "standard",
    resaleValue: "",
    downPayment: "",
    interestRate: "",
    termMonths: "",
    balloon: "",
    installmentOverride: "",
    specialPayment: "",
    monthlyRate: "",
    leasingTerm: "",
    kmLimit: "",
    excessKmPrice: "",
    fees: "",
    costItems: [],
    custom: {},
  };
}

/** For "Speichern & nächstes": make, dealer and the running costs stay, everything else is empty again. */
export function nextCarForm(form: CarForm): CarForm {
  return {
    ...emptyCarForm(),
    make: form.make,
    dealer: form.dealer,
    insurance: form.insurance,
    tax: form.tax,
    maintenance: form.maintenance,
    costItems: form.costItems.map((item) => ({ ...item })),
  };
}

const opt = (value: number | undefined) => (value === undefined ? "" : String(value));
const optDecimal = (value: number | undefined, digits: number) =>
  value === undefined ? "" : formatDecimal(value, digits);

export function formFromCar(data: CarInput): CarForm {
  const a = data.acquisition;
  return {
    make: data.make,
    model: data.model,
    variant: data.variant ?? "",
    dealer: data.dealer ?? "",
    offerUrl: data.offerUrl ?? "",
    condition: data.condition,
    firstRegistration: data.firstRegistration ? monthYear(data.firstRegistration) : "",
    mileageKm: opt(data.mileageKm),
    archived: data.archived ?? false,
    note: data.note ?? "",
    powerHp: opt(data.powerHp),
    transmission: data.transmission ?? "",
    body: data.body ?? "",
    tankLiters: opt(data.tankLiters),
    batteryKwh: optDecimal(data.batteryKwh, 1),
    bootLiters: opt(data.bootLiters),
    price: centsToInput(data.price),
    drive: data.drive,
    fuelConsumption: optDecimal(data.fuelConsumption, 1),
    electricConsumption: optDecimal(data.electricConsumption, 1),
    electricShare: opt(data.electricSharePercent),
    insurance: centsToInput(data.insurancePerYear),
    tax: centsToInput(data.taxPerYear),
    maintenance: centsToInput(data.maintenancePerYear),
    acquisition: a.kind,
    resaleValue: centsToInput(a.resaleValue),
    downPayment: centsToInput(a.downPayment),
    interestRate: optDecimal(a.interestRate, 3),
    termMonths: a.kind === "financing" ? opt(a.termMonths) : "",
    balloon: centsToInput(a.balloon),
    installmentOverride: centsToInput(a.installmentOverride),
    specialPayment: centsToInput(a.specialPayment),
    monthlyRate: centsToInput(a.monthlyRate),
    leasingTerm: a.kind === "leasing" ? opt(a.termMonths) : "",
    kmLimit: opt(a.kmLimitPerYear),
    excessKmPrice: optDecimal(a.excessKmPrice, 3),
    fees: centsToInput(a.fees),
    costItems: (data.costItems ?? []).map((item) => ({
      name: item.name,
      amount: centsToInput(item.amountPerYear),
    })),
    custom: Object.fromEntries(
      (data.customValues ?? []).map((v) => [
        v.fieldId,
        v.numberValue !== undefined
          ? new Intl.NumberFormat("de-DE", { maximumFractionDigits: 2, useGrouping: false }).format(
              v.numberValue,
            )
          : (v.textValue ?? ""),
      ]),
    ),
  };
}

/** The standard purchase of the settings as an own financing offer to edit ("eigenes Angebot eintragen"). */
export function standardAsOffer(form: CarForm, settings: CarSettings): CarForm {
  const price = parseAmountInput(form.price);
  const share = (permille: number) =>
    price === null ? "" : centsToInput(Math.round((price * permille) / 1000));
  if (settings.defaultAcquisition === "cash") return { ...form, acquisition: "cash" };
  return {
    ...form,
    acquisition: "financing",
    downPayment: form.downPayment || share(settings.defaultDownPaymentPermille),
    interestRate: form.interestRate || formatDecimal(settings.defaultInterestRate, 3),
    termMonths: form.termMonths || String(settings.defaultTermMonths),
    balloon: form.balloon || share(settings.defaultBalloonPermille),
  };
}

/** `MM/JJJJ` or `MM.JJJJ` → `JJJJ-MM`, `null` if malformed. */
export function parseMonthYear(text: string): string | null {
  const match = /^(0?[1-9]|1[0-2])[/.](\d{4})$/.exec(text.trim());
  if (!match) return null;
  return `${match[2]}-${match[1]!.padStart(2, "0")}`;
}

type Parsed = { input?: CarInput; errors: CarErrors };

/**
 * Checks the form and builds the API input. Only the fields of the chosen drive and acquisition are sent. The server
 * checks the rest (lengths, the financing's rules) and answers with field messages.
 */
export function toCarInput(form: CarForm, fields: readonly CustomField[]): Parsed {
  const errors: CarErrors = {};
  const required = (key: string, text: string, message: string) => {
    if (!text.trim()) errors[key] = message;
  };
  const integer = (key: string, text: string): number | undefined => {
    if (!text.trim()) return undefined;
    const value = parseInteger(text);
    if (value === null) errors[key] = "Bitte eine ganze Zahl eingeben.";
    return value ?? undefined;
  };
  const dec = (key: string, text: string, digits: number): number | undefined => {
    if (!text.trim()) return undefined;
    const value = parseDecimal(text, digits);
    if (value === null)
      errors[key] =
        `Bitte eine Zahl mit höchstens ${digits} ${digits === 1 ? "Nachkommastelle" : "Nachkommastellen"} eingeben.`;
    return value ?? undefined;
  };
  const amount = (key: string, text: string, need: boolean): number | undefined => {
    if (!text.trim()) {
      if (need) errors[key] = "Bitte einen Betrag eingeben (0 = keiner).";
      return need ? undefined : undefined;
    }
    const value = parseNonNegative(text);
    if (value === null) errors[key] = "Bitte einen Betrag wie 1.234,56 eingeben.";
    return value ?? undefined;
  };
  const running = (key: string, text: string) => (text.trim() ? amount(key, text, false) : 0);

  required("make", form.make, "Bitte die Marke eingeben.");
  required("model", form.model, "Bitte das Modell eingeben.");
  const price = form.price.trim() ? parseAmountInput(form.price) : null;
  if (price === null) errors.price = "Bitte den Preis eingeben, z. B. 32.000,00.";

  let firstRegistration: string | undefined;
  if (form.condition === "used" && form.firstRegistration.trim()) {
    firstRegistration = parseMonthYear(form.firstRegistration) ?? undefined;
    if (!firstRegistration) errors.firstRegistration = "Bitte als MM/JJJJ eingeben.";
  }
  const burns = form.drive !== "electric";
  const charges = form.drive !== "combustion";
  if (burns) required("fuelConsumption", form.fuelConsumption, "Bitte den Verbrauch eingeben.");
  if (charges)
    required("electricConsumption", form.electricConsumption, "Bitte den Stromverbrauch eingeben.");
  if (form.drive === "plugin_hybrid")
    required("electricSharePercent", form.electricShare, "Bitte den elektrischen Anteil eingeben.");

  const acquisition: CarAcquisition = { kind: form.acquisition };
  if (form.acquisition === "standard" || form.acquisition === "cash") {
    acquisition.resaleValue = amount("acquisition.resaleValue", form.resaleValue, false);
  } else if (form.acquisition === "financing") {
    acquisition.downPayment = amount("acquisition.downPayment", form.downPayment, true);
    required("acquisition.interestRate", form.interestRate, "Bitte den Sollzins eingeben.");
    acquisition.interestRate = dec("acquisition.interestRate", form.interestRate, 3);
    required("acquisition.termMonths", form.termMonths, "Bitte die Laufzeit eingeben.");
    acquisition.termMonths = integer("acquisition.termMonths", form.termMonths);
    acquisition.balloon = amount("acquisition.balloon", form.balloon, true);
    if (form.installmentOverride.trim()) {
      const rate = parseAmountInput(form.installmentOverride);
      if (rate === null) errors["acquisition.installmentOverride"] = "Bitte einen Betrag eingeben.";
      acquisition.installmentOverride = rate ?? undefined;
    }
    acquisition.resaleValue = amount("acquisition.resaleValue", form.resaleValue, false);
  } else {
    acquisition.specialPayment = amount("acquisition.specialPayment", form.specialPayment, true);
    required("acquisition.monthlyRate", form.monthlyRate, "Bitte die Leasingrate eingeben.");
    acquisition.monthlyRate = amount("acquisition.monthlyRate", form.monthlyRate, false);
    required("acquisition.termMonths", form.leasingTerm, "Bitte die Laufzeit eingeben.");
    acquisition.termMonths = integer("acquisition.termMonths", form.leasingTerm);
    required("acquisition.kmLimitPerYear", form.kmLimit, "Bitte die Freikilometer eingeben.");
    acquisition.kmLimitPerYear = integer("acquisition.kmLimitPerYear", form.kmLimit);
    acquisition.excessKmPrice = form.excessKmPrice.trim()
      ? dec("acquisition.excessKmPrice", form.excessKmPrice, 3)
      : 0;
    acquisition.fees = form.fees.trim() ? amount("acquisition.fees", form.fees, false) : 0;
  }

  const costItems = form.costItems
    .map((item, index) => ({ item, index }))
    .filter(({ item }) => item.name.trim() || item.amount.trim())
    .map(({ item, index }) => {
      if (!item.name.trim()) errors[`costItems[${index}].name`] = "Bitte einen Namen eingeben.";
      return {
        name: item.name.trim(),
        amountPerYear: (running(`costItems[${index}].amountPerYear`, item.amount) ?? 0) as number,
      };
    });

  const customValues = fields.flatMap((field): S["CarCustomValue"][] => {
    const text = (form.custom[field.id] ?? "").trim();
    if (!text) return [];
    if (field.kind === "text") return [{ fieldId: field.id, textValue: text }];
    const number = /^-?\d{1,12}([.,]\d{1,2})?$/.test(text) ? Number(text.replace(",", ".")) : null;
    if (number === null) {
      errors[`custom.${field.id}`] = "Bitte eine Zahl mit höchstens 2 Nachkommastellen eingeben.";
      return [];
    }
    return [{ fieldId: field.id, numberValue: number }];
  });

  const input: CarInput = {
    make: form.make.trim(),
    model: form.model.trim(),
    variant: form.variant.trim() || undefined,
    dealer: form.dealer.trim() || undefined,
    offerUrl: form.offerUrl.trim() || undefined,
    condition: form.condition,
    firstRegistration,
    mileageKm: form.condition === "used" ? integer("mileageKm", form.mileageKm) : undefined,
    archived: form.archived,
    note: form.note.trim() || undefined,
    powerHp: integer("powerHp", form.powerHp),
    transmission: form.transmission || undefined,
    body: form.body || undefined,
    tankLiters: burns ? integer("tankLiters", form.tankLiters) : undefined,
    batteryKwh: charges ? dec("batteryKwh", form.batteryKwh, 1) : undefined,
    bootLiters: integer("bootLiters", form.bootLiters),
    price: price ?? 0,
    drive: form.drive,
    fuelConsumption: burns ? dec("fuelConsumption", form.fuelConsumption, 1) : undefined,
    electricConsumption: charges
      ? dec("electricConsumption", form.electricConsumption, 1)
      : undefined,
    electricSharePercent:
      form.drive === "plugin_hybrid"
        ? integer("electricSharePercent", form.electricShare)
        : undefined,
    insurancePerYear: running("insurancePerYear", form.insurance) ?? 0,
    taxPerYear: running("taxPerYear", form.tax) ?? 0,
    maintenancePerYear: running("maintenancePerYear", form.maintenance) ?? 0,
    acquisition,
    costItems,
    customValues,
  };
  return Object.keys(errors).length > 0 ? { errors } : { input, errors };
}

/** The server's field names map to the form's error keys one to one, except custom values. */
export function serverCarErrors(
  errors: Record<string, string>,
  values: readonly { fieldId: number }[],
): CarErrors {
  const result: CarErrors = {};
  for (const [field, message] of Object.entries(errors)) {
    const custom = /^customValues\[(\d+)\]/.exec(field);
    if (custom) {
      const value = values[Number(custom[1])];
      result[value ? `custom.${value.fieldId}` : "form"] = message;
    } else {
      result[field] = message;
    }
  }
  return result;
}

// --- settings form ---------------------------------------------------------------------------------------------------------

export type SettingsForm = {
  kmPerYear: string;
  holdingMonths: string;
  fuelPrice: string;
  electricityPrice: string;
  opportunityRate: string;
  defaultAcquisition: "cash" | "financing";
  downPayment: string;
  interestRate: string;
  termMonths: string;
  balloon: string;
  resale: string;
};

export function settingsForm(s: CarSettings): SettingsForm {
  return {
    kmPerYear: formatInteger(s.kmPerYear),
    holdingMonths: String(s.holdingMonths),
    fuelPrice: formatDecimal(s.fuelPrice, 3),
    electricityPrice: formatDecimal(s.electricityPrice, 3),
    opportunityRate: formatDecimal(s.opportunityRate, 2),
    defaultAcquisition: s.defaultAcquisition,
    downPayment: permilleText(s.defaultDownPaymentPermille),
    interestRate: formatDecimal(s.defaultInterestRate, 3),
    termMonths: String(s.defaultTermMonths),
    balloon: permilleText(s.defaultBalloonPermille),
    resale: permilleText(s.defaultResalePermille),
  };
}

/** Parses the settings form; `errors` by API field name. The ranges are checked by the server. */
export function toSettings(form: SettingsForm): { settings?: CarSettings; errors: CarErrors } {
  const errors: CarErrors = {};
  const check = <T>(key: string, value: T | null, message: string): T => {
    if (value === null) errors[key] = message;
    return value as T;
  };
  const settings: CarSettings = {
    kmPerYear: check("kmPerYear", parseInteger(form.kmPerYear), "Bitte eine ganze Zahl eingeben."),
    holdingMonths: check(
      "holdingMonths",
      parseInteger(form.holdingMonths),
      "Bitte Monate eingeben.",
    ),
    fuelPrice: check(
      "fuelPrice",
      parseDecimal(form.fuelPrice, 3),
      "Bitte einen Preis wie 1,800 eingeben.",
    ),
    electricityPrice: check(
      "electricityPrice",
      parseDecimal(form.electricityPrice, 3),
      "Bitte einen Preis wie 0,350 eingeben.",
    ),
    opportunityRate: check(
      "opportunityRate",
      parseDecimal(form.opportunityRate, 2),
      "Bitte einen Zins wie 2,00 eingeben.",
    ),
    defaultAcquisition: form.defaultAcquisition,
    defaultDownPaymentPermille: check(
      "defaultDownPaymentPermille",
      parsePermille(form.downPayment),
      "Bitte % mit höchstens einer Nachkommastelle eingeben.",
    ),
    defaultInterestRate: check(
      "defaultInterestRate",
      parseDecimal(form.interestRate, 3),
      "Bitte einen Zins wie 3,990 eingeben.",
    ),
    defaultTermMonths: check(
      "defaultTermMonths",
      parseInteger(form.termMonths),
      "Bitte Monate eingeben.",
    ),
    defaultBalloonPermille: check(
      "defaultBalloonPermille",
      parsePermille(form.balloon),
      "Bitte % mit höchstens einer Nachkommastelle eingeben.",
    ),
    defaultResalePermille: check(
      "defaultResalePermille",
      parsePermille(form.resale),
      "Bitte % mit höchstens einer Nachkommastelle eingeben.",
    ),
  };
  return Object.keys(errors).length > 0 ? { errors } : { settings, errors };
}

export function sameSettings(a: CarSettings, b: CarSettings): boolean {
  const keys: (keyof CarSettings)[] = [
    "kmPerYear",
    "holdingMonths",
    "fuelPrice",
    "electricityPrice",
    "opportunityRate",
    "defaultAcquisition",
    "defaultDownPaymentPermille",
    "defaultInterestRate",
    "defaultTermMonths",
    "defaultBalloonPermille",
    "defaultResalePermille",
  ];
  return keys.every((key) => a[key] === b[key]);
}
