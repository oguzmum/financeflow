import type { ReactNode } from "react";
import { Link, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { ButtonLink, EmptyState, ErrorState, LoadingState, PageHeader } from "../../components";
import { cents, formatCents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { useComparison, useCustomFields } from "./api";
import {
  CONDITION_LABEL,
  type Car,
  type CostDetails,
  type CustomField,
  MAX_COMPARED,
  TRANSMISSION_LABEL,
  bestIndexes,
  breakdownRows,
  carName,
  conditionDetail,
  consumptionText,
  customValueText,
  formatEuros,
  formatInteger,
  oneOffText,
  rangeText,
  settingsSummary,
  storageText,
  totalRange,
} from "./model";
import { AcquisitionTag, BreakdownBar, ESTIMATE_NOTE } from "./parts";

const money = (value: number) => formatCents(cents(value));

export const FORMULA_NOTE =
  "Vollkosten = (Wertverlust bzw. Leasing + Zinsen + entgangene Zinsen) über die Haltedauer verteilt, plus Versicherung, Steuer, Wartung, Energie und eigene Positionen pro Monat.";

/** `ids=3,7,12` → [3, 7, 12]: distinct positive ids, at most four. */
export function parseIds(text: string | null): number[] {
  if (!text) return [];
  const ids = text
    .split(",")
    .map((part) => Number(part))
    .filter((id) => Number.isInteger(id) && id > 0);
  return [...new Set(ids)].slice(0, MAX_COMPARED);
}

type Entry = { car: Car; details: CostDetails };

type Row = {
  key: string;
  label: ReactNode;
  values: ReactNode[];
  /** marks "● bester Wert" */
  best?: number[];
  className?: string;
};

function dataRows(entries: readonly Entry[], fields: readonly CustomField[]): Row[] {
  const cars = entries.map((e) => e.car);
  const num = (pick: (car: Car) => number | undefined, better: "low" | "high") =>
    bestIndexes(cars.map(pick), better);
  // consumption is only comparable between cars of the same drive
  const sameDrive = cars.every((car) => car.data.drive === cars[0]?.data.drive);
  const consumption = (car: Car) =>
    car.data.drive === "electric" ? car.data.electricConsumption : car.data.fuelConsumption;
  return [
    { key: "dealer", label: "Händler", values: cars.map((c) => c.data.dealer ?? "–") },
    {
      key: "price",
      label: "Preis",
      values: cars.map((c) => formatEuros(c.data.price)),
      best: num((c) => c.data.price, "low"),
    },
    {
      key: "condition",
      label: "Zustand",
      values: cars.map((c) =>
        [CONDITION_LABEL[c.data.condition], conditionDetail(c.data)].filter(Boolean).join(" · "),
      ),
    },
    {
      key: "power",
      label: "Leistung",
      values: cars.map((c) =>
        c.data.powerHp !== undefined ? `${formatInteger(c.data.powerHp)} PS` : "–",
      ),
      best: num((c) => c.data.powerHp, "high"),
    },
    {
      key: "transmission",
      label: "Getriebe",
      values: cars.map((c) =>
        c.data.transmission ? TRANSMISSION_LABEL[c.data.transmission] : "–",
      ),
    },
    {
      key: "consumption",
      label: "Verbrauch",
      values: cars.map((c) => consumptionText(c.data, true)),
      best: sameDrive && cars[0]?.data.drive !== "plugin_hybrid" ? num(consumption, "low") : [],
    },
    { key: "storage", label: "Tank / Akku", values: cars.map((c) => storageText(c.data)) },
    {
      key: "range",
      label: "Reichweite",
      values: cars.map((c) => rangeText(c.keyFigures)),
      best: num((c) => totalRange(c.keyFigures), "high"),
    },
    {
      key: "boot",
      label: "Kofferraum",
      values: cars.map((c) =>
        c.data.bootLiters !== undefined ? `${formatInteger(c.data.bootLiters)} l` : "–",
      ),
      best: num((c) => c.data.bootLiters, "high"),
    },
    ...fields.map((field) => ({
      key: `f${field.id}`,
      label: (
        <>
          {field.name} <span className="ff-muted">(eigenes Feld)</span>
        </>
      ),
      values: cars.map((c) => customValueText(c, field)),
    })),
  ];
}

function costRows(entries: readonly Entry[]): { top: Row[]; breakdown: Row[] } {
  const figures = entries.map((e) => e.car.keyFigures);
  const lowest = Math.min(...figures.map((k) => k.fullCostPerMonth));
  const top: Row[] = [
    {
      key: "full",
      label: "Vollkosten / Monat",
      className: "app-compare__full",
      best: bestIndexes(
        figures.map((k) => k.fullCostPerMonth),
        "low",
      ),
      values: figures.map((k) => (
        <>
          <span className="amount-lg">{money(k.fullCostPerMonth)}</span>
          <div className="text-small ff-muted">
            {k.fullCostPerMonth === lowest
              ? "günstigster"
              : `+${money(k.fullCostPerMonth - lowest)} ggü. günstigstem`}
          </div>
        </>
      )),
    },
    {
      key: "perKm",
      label: "pro km",
      values: figures.map((k) => money(k.costPerKm)),
      best: bestIndexes(
        figures.map((k) => k.costPerKm),
        "low",
      ),
    },
    {
      key: "account",
      label: "Monatlich vom Konto",
      values: entries.map(({ car, details }) => (
        <>
          {money(car.keyFigures.fromAccountPerMonth)}
          {details.installment !== undefined && (
            <div className="text-small ff-muted">
              davon Rate {money(details.installment)}, {car.keyFigures.months} Monate
            </div>
          )}
        </>
      )),
      best: bestIndexes(
        figures.map((k) => k.fromAccountPerMonth),
        "low",
      ),
    },
    {
      key: "oneOffs",
      label: "Einmalig",
      values: entries.map(({ car, details }) =>
        details.oneOffs.length === 0 ? (
          "–"
        ) : (
          <ul className="app-compare__oneoffs">
            {details.oneOffs.map((oneOff) => (
              <li key={`${oneOff.kind}-${oneOff.month}`}>
                {money(oneOff.amount)}{" "}
                <span className="text-small ff-muted">
                  {oneOffText(oneOff, car.keyFigures.months)}
                </span>
              </li>
            ))}
          </ul>
        ),
      ),
    },
    {
      key: "bar",
      label: "Aufteilung",
      values: entries.map(({ car, details }) => (
        <BreakdownBar lines={details.breakdown} name={carName(car.data)} />
      )),
    },
  ];
  const breakdown = breakdownRows(entries.map((e) => e.details)).map((row) => ({
    key: row.key,
    label: row.label,
    values: row.amounts.map((amount) => (amount === undefined ? "–" : money(amount))),
  }));
  return { top, breakdown };
}

function Value({ row, index }: { row: Row; index: number }) {
  const best = row.best?.includes(index);
  return (
    <>
      {row.values[index]}
      {best && (
        <span className="app-compare__best" title="bester Wert">
          {" "}
          ●<span className="app-visually-hidden"> bester Wert</span>
        </span>
      )}
    </>
  );
}

/**
 * Vergleich (WP-47): two to four cars side by side under the same parameters: full cost, from the account, one-off
 * payments, the breakdown per month and the vehicle data with the best value marked. A table from 900px, a card per
 * car on phones.
 */
export function ComparisonPage() {
  const [params] = useSearchParams();
  const ids = parseIds(params.get("ids"));
  const comparison = useComparison(ids);
  const fields = useCustomFields();
  const table = useMediaQuery("(min-width: 900px)");

  const back = (
    <Link to="/autokosten" className="app-back">
      ← Autoliste
    </Link>
  );
  if (ids.length === 0) {
    return (
      <>
        <PageHeader title="Vergleich" context={back} />
        <EmptyState
          title="Keine Autos gewählt"
          action={<ButtonLink to="/autokosten">Zur Autoliste</ButtonLink>}
        >
          In der Autoliste bis zu {MAX_COMPARED} Autos ankreuzen und „Vergleichen“ wählen.
        </EmptyState>
      </>
    );
  }
  if (comparison.isPending || fields.isPending) {
    return (
      <>
        <PageHeader title="Vergleich" context={back} />
        <LoadingState />
      </>
    );
  }
  if (comparison.isError || fields.isError) {
    return (
      <>
        <PageHeader title="Vergleich" context={back} />
        <ErrorState
          title="Vergleich nicht geladen"
          action={<ButtonLink to="/autokosten">Zur Autoliste</ButtonLink>}
        >
          {errorMessage(comparison.error ?? fields.error)}
        </ErrorState>
      </>
    );
  }

  const entries: Entry[] = comparison.data.cars;
  const { top, breakdown } = costRows(entries);
  const data = dataRows(entries, fields.data);
  const sums = entries.map(({ details }) => details.breakdown.reduce((s, l) => s + l.amount, 0));
  const hints = entries.flatMap(({ car }) =>
    car.keyFigures.hints.map((hint) => `${carName(car.data)}: ${hint}`),
  );

  return (
    <>
      <PageHeader
        title={`Vergleich: ${entries.length} ${entries.length === 1 ? "Auto" : "Autos"}`}
        context={back}
      />
      <p className="text-small ff-muted app-compare__settings">
        {settingsSummary(comparison.data.settings)} · <Link to="/autokosten">ändern</Link>
      </p>

      {table ? (
        <div className="ff-table-wrap">
          <table className="ff-table app-compare">
            <caption className="app-visually-hidden">Vergleich</caption>
            <thead>
              <tr>
                <td />
                {entries.map(({ car }) => (
                  <th key={car.id} scope="col" className="app-compare__car">
                    <span className="text-body-strong">{carName(car.data)}</span>
                    <div>
                      <AcquisitionTag car={car} />
                    </div>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {top.map((row) => (
                <tr key={row.key} className={row.className}>
                  <th scope="row" className="app-th-plain">
                    {row.label}
                  </th>
                  {entries.map((entry, index) => (
                    <td key={entry.car.id}>
                      <Value row={row} index={index} />
                    </td>
                  ))}
                </tr>
              ))}
              <tr className="app-compare__group">
                <th scope="colgroup" colSpan={entries.length + 1} className="text-label ff-muted">
                  AUFTEILUNG PRO MONAT
                </th>
              </tr>
              {breakdown.map((row) => (
                <tr key={row.key}>
                  <th scope="row" className="app-th-plain">
                    {row.label}
                  </th>
                  {entries.map((entry, index) => (
                    <td key={entry.car.id} className="num">
                      <Value row={row} index={index} />
                    </td>
                  ))}
                </tr>
              ))}
              <tr className="app-compare__sum">
                <th scope="row" className="app-th-plain">
                  Summe
                </th>
                {sums.map((sum, index) => (
                  <td key={entries[index]!.car.id} className="num">
                    {money(sum)}
                  </td>
                ))}
              </tr>
              <tr className="app-compare__group">
                <th scope="colgroup" colSpan={entries.length + 1} className="text-label ff-muted">
                  FAHRZEUGDATEN · <span className="app-compare__best">●</span> bester Wert
                </th>
              </tr>
              {data.map((row) => (
                <tr key={row.key}>
                  <th scope="row" className="app-th-plain">
                    {row.label}
                  </th>
                  {entries.map((entry, index) => (
                    <td key={entry.car.id}>
                      <Value row={row} index={index} />
                    </td>
                  ))}
                </tr>
              ))}
              <tr>
                <td />
                {entries.map(({ car }) => (
                  <td key={car.id}>
                    <ButtonLink to={`/autokosten?edit=${car.id}`} variant="ghost">
                      Bearbeiten
                    </ButtonLink>
                  </td>
                ))}
              </tr>
            </tbody>
          </table>
        </div>
      ) : (
        <ul className="app-compare-cards">
          {entries.map(({ car }, index) => (
            <li key={car.id} className="ff-card app-compare-card">
              <h2 className="text-heading">{carName(car.data)}</h2>
              <AcquisitionTag car={car} />
              <dl className="app-compare-card__list">
                {top.map((row) => (
                  <div key={row.key} className={row.className}>
                    <dt className="text-small ff-muted">{row.label}</dt>
                    <dd>
                      <Value row={row} index={index} />
                    </dd>
                  </div>
                ))}
              </dl>
              <h3 className="text-label ff-muted">AUFTEILUNG PRO MONAT</h3>
              <dl className="app-compare-card__list">
                {breakdown.map((row) => (
                  <div key={row.key}>
                    <dt className="text-small ff-muted">{row.label}</dt>
                    <dd className="ff-amount">
                      <Value row={row} index={index} />
                    </dd>
                  </div>
                ))}
              </dl>
              <h3 className="text-label ff-muted">FAHRZEUGDATEN</h3>
              <dl className="app-compare-card__list">
                {data.map((row) => (
                  <div key={row.key}>
                    <dt className="text-small ff-muted">{row.label}</dt>
                    <dd>
                      <Value row={row} index={index} />
                    </dd>
                  </div>
                ))}
              </dl>
              <ButtonLink to={`/autokosten?edit=${car.id}`} variant="ghost">
                Bearbeiten
              </ButtonLink>
            </li>
          ))}
        </ul>
      )}

      <div className="app-car-notes text-small ff-muted">
        {hints.map((hint) => (
          <p key={hint} className="app-car-hint">
            {hint}
          </p>
        ))}
        <p>{FORMULA_NOTE}</p>
        <p>{ESTIMATE_NOTE}</p>
      </div>
    </>
  );
}
