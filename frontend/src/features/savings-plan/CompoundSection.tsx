import { useState } from "react";
import type { CompoundInterest, CompoundResult } from "../../api/types";
import {
  Amount,
  AmountInput,
  Button,
  Field,
  HoverChart,
  type HoverPoint,
  Icon,
  Input,
  Legend,
} from "../../components";
import { formatAmount } from "../../lib/format";
import { type Cents, cents, parseAmountInput } from "../../lib/money";
import { axisTicks } from "../reports/model";
import { MAX_RATES, formatAxisShort, formatRate, rateColor } from "./model";

type InputsProps = {
  startText: string;
  onStartText: (text: string) => void;
  startError?: string;
  startHelp: string;
  returnText: string;
  onReturnText: (text: string) => void;
  returnError?: string;
  rates: readonly Cents[];
  currentRate: Cents | null;
  onRates: (rates: Cents[]) => void;
};

/** Start capital, return p.a. and the compared rates as chips (add up to four, remove). */
export function CompoundInputs(props: InputsProps) {
  const { rates, currentRate, onRates } = props;
  const [adding, setAdding] = useState(false);
  const [newRate, setNewRate] = useState("");
  const [newError, setNewError] = useState<string>();

  const add = () => {
    const value = newRate.trim() === "0" ? cents(0) : parseAmountInput(newRate);
    if (value === null) {
      setNewError("Bitte einen Betrag eingeben.");
      return;
    }
    onRates([...rates, value]);
    setAdding(false);
    setNewRate("");
    setNewError(undefined);
  };

  return (
    <div className="app-sp-inputs">
      <Field
        label="Startkapital"
        help={props.startHelp}
        error={props.startError}
        className="app-sp-start"
      >
        {(control) => (
          <AmountInput
            {...control}
            value={props.startText}
            onChange={(e) => props.onStartText(e.target.value)}
          />
        )}
      </Field>
      <Field
        label="Rendite p.a."
        help={"−10 bis 20\u00a0%"}
        error={props.returnError}
        className="app-sp-return"
      >
        {(control) => (
          <div className="ff-input-wrap">
            <Input
              {...control}
              inputMode="decimal"
              className="ff-input--amount"
              value={props.returnText}
              onChange={(e) => props.onReturnText(e.target.value)}
            />
            <span className="ff-input-wrap__suffix" aria-hidden="true">
              %
            </span>
          </div>
        )}
      </Field>
      <div className="ff-field app-sp-rates">
        <span className="ff-field__label" id="sp-rates-label">
          Monatliche Raten (bis {MAX_RATES})
        </span>
        <ul className="app-sp-chips" aria-labelledby="sp-rates-label">
          {rates.map((rate, index) => (
            <li key={`${index}-${rate}`} className="ff-chip app-sp-chip">
              <i
                className="ff-chip__dot"
                style={{ background: rateColor(index) }}
                aria-hidden="true"
              />
              <span>{formatRate(rate)}</span>
              {index === 0 && currentRate !== null && rate === currentRate && (
                <span className="ff-muted">(aktuell)</span>
              )}
              {rates.length > 1 && (
                <button
                  type="button"
                  className="app-sp-chip__remove"
                  aria-label={`Rate ${formatRate(rate)} entfernen`}
                  onClick={() => onRates(rates.filter((_, i) => i !== index))}
                >
                  <Icon name="close" />
                </button>
              )}
            </li>
          ))}
          {rates.length < MAX_RATES && !adding && (
            <li>
              <Button variant="ghost" onClick={() => setAdding(true)}>
                <Icon name="plus" className="app-btn-icon" /> Rate hinzufügen
              </Button>
            </li>
          )}
        </ul>
        {adding && (
          <div className="app-sp-add">
            <Field label="Neue Rate" error={newError}>
              {(control) => (
                <AmountInput
                  {...control}
                  autoFocus
                  value={newRate}
                  onChange={(e) => setNewRate(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") add();
                  }}
                />
              )}
            </Field>
            <Button onClick={add}>Hinzufügen</Button>
            <Button variant="ghost" onClick={() => setAdding(false)}>
              Abbrechen
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}

const yearsLabel = (years: number) => `${years} Jahre`;

function ValueCell({ value }: { value: CompoundResult["horizons"][number] }) {
  return (
    <>
      <div className="app-sp-end">
        <Amount value={cents(value.endValue)} />
      </div>
      <div className="text-small ff-muted">
        {formatAmount(cents(value.paidIn))} eingezahlt ·{" "}
        <Amount value={cents(value.gain)} kind="neutral" plus className="app-sp-gain" />
      </div>
    </>
  );
}

/** Horizons × rates: a table on wide screens, one card per horizon on phones. */
export function CompoundTable({ data, wide }: { data: CompoundInterest; wide: boolean }) {
  const horizons = data.results[0]?.horizons.map((h) => h.years) ?? [];
  if (wide) {
    return (
      <div className="ff-table-wrap">
        <table className="ff-table" aria-label="Zinseszins nach Laufzeit">
          <thead>
            <tr>
              <th>Laufzeit</th>
              {data.results.map((result, i) => (
                <th key={i} className="num">
                  {formatRate(cents(result.rate))} / Monat
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {horizons.map((years, row) => (
              <tr key={years}>
                <td className="text-body-strong">{yearsLabel(years)}</td>
                {data.results.map((result, i) => (
                  <td key={i} className="num">
                    <ValueCell value={result.horizons[row]!} />
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    );
  }
  return (
    <div className="app-sp-cards" aria-label="Zinseszins nach Laufzeit">
      {horizons.map((years, row) => (
        <section key={years} className="app-rows" aria-label={yearsLabel(years)}>
          <div className="ff-rows__day">
            <span>{yearsLabel(years)}</span>
            <span>Endwert</span>
          </div>
          <ul className="ff-rows">
            {data.results.map((result, i) => {
              const value = result.horizons[row]!;
              return (
                <li key={i} className="ff-row">
                  <span className="ff-row__main">{formatRate(cents(result.rate))} / Monat</span>
                  <span className="ff-row__meta">
                    {formatAmount(cents(value.paidIn))} eingezahlt ·{" "}
                    {formatAmount(cents(value.gain), "neutral", true)}
                  </span>
                  <Amount value={cents(value.endValue)} />
                </li>
              );
            })}
          </ul>
        </section>
      ))}
    </div>
  );
}

const WIDTH = 1000;
const HEIGHT = 250;
const LEFT = 64;
const RIGHT = 976;
const TOP = 16;
const BOTTOM = 220;

/** Yearly values over 40 years, one line per rate; for the first rate stacked areas paid in / gain. */
export function CompoundChart({ data }: { data: CompoundInterest }) {
  const all = data.results.flatMap((r) => r.yearly.flatMap((y) => [y.endValue, y.paidIn]));
  const ticks = axisTicks(Math.max(...all, 1));
  const max = ticks.at(-1)!;
  const lastYear = data.results[0]?.yearly.at(-1)?.years ?? 40;
  const x = (year: number) => LEFT + (year / lastYear) * (RIGHT - LEFT);
  const y = (value: number) => BOTTOM - (Math.max(value, 0) / max) * (BOTTOM - TOP);
  const line = (points: readonly { years: number; v: number }[]) =>
    points.map((p) => `${x(p.years).toFixed(1)},${y(p.v).toFixed(1)}`).join(" ");
  const first = data.results[0];
  const summary = data.results
    .map((r) => `${formatRate(cents(r.rate))}: ${formatAmount(cents(r.yearly.at(-1)!.endValue))}`)
    .join(", ");
  const thisYear = new Date().getFullYear();
  const hover: HoverPoint[] = (first?.yearly ?? []).map((point, index) => ({
    x: x(point.years),
    title: point.years === 0 ? "Heute" : `Nach ${point.years} Jahren (${thisYear + point.years})`,
    rows: [
      ...data.results.map((result, i) => ({
        label: `${formatRate(cents(result.rate))} / Monat`,
        value: formatAmount(cents(result.yearly[index]?.endValue ?? 0)),
        color: rateColor(i),
      })),
      {
        label: `${formatRate(cents(first!.rate))}: eingezahlt`,
        value: formatAmount(cents(point.paidIn)),
        muted: true,
      },
      {
        label: `${formatRate(cents(first!.rate))}: Ertrag`,
        value: formatAmount(cents(point.endValue - point.paidIn), "neutral", true),
        muted: true,
      },
    ],
    dots: data.results.map((result, i) => ({
      y: y(result.yearly[index]?.endValue ?? 0),
      color: rateColor(i),
    })),
  }));

  return (
    <div className="app-sp-chart">
      <div className="ff-card__head">
        <h3 className="text-heading app-card-text">Verlauf über {lastYear} Jahre</h3>
      </div>
      <Legend
        items={[
          ...data.results.map((r, i) => ({
            label: formatRate(cents(r.rate)),
            color: rateColor(i),
          })),
          ...(first
            ? [
                {
                  label: `${formatRate(cents(first.rate))}: Eingezahlt`,
                  color: "var(--surface-sunken)",
                },
                { label: `${formatRate(cents(first.rate))}: Ertrag`, color: "var(--accent-soft)" },
              ]
            : []),
        ]}
      />
      <HoverChart
        width={WIDTH}
        height={HEIGHT}
        top={TOP}
        bottom={BOTTOM}
        label={`Wert nach ${lastYear} Jahren: ${summary}`}
        points={hover}
      >
        {ticks.map((tick) => (
          <g key={tick}>
            <line className="grid" x1={LEFT} x2={RIGHT} y1={y(tick)} y2={y(tick)} />
            <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
              {formatAxisShort(tick)}
            </text>
          </g>
        ))}
        {first && (
          <>
            <polygon
              className="app-sp-area-gain"
              points={`${line(first.yearly.map((p) => ({ years: p.years, v: p.endValue })))} ${x(lastYear)},${BOTTOM} ${x(0)},${BOTTOM}`}
            />
            <polygon
              className="app-sp-area-paid"
              points={`${line(first.yearly.map((p) => ({ years: p.years, v: Math.min(p.paidIn, p.endValue) })))} ${x(lastYear)},${BOTTOM} ${x(0)},${BOTTOM}`}
            />
          </>
        )}
        {[0, 10, 20, 30, 40]
          .filter((year) => year <= lastYear)
          .map((year) => (
            <text key={year} className="axis" x={x(year)} y={HEIGHT - 8} textAnchor="middle">
              {year === 0 ? "heute" : `${year} J`}
            </text>
          ))}
        {data.results
          .map((result, i) => (
            <polyline
              key={i}
              fill="none"
              stroke={rateColor(i)}
              strokeWidth={2.5}
              strokeLinejoin="round"
              strokeDasharray={i === 2 ? "6 4" : undefined}
              points={line(result.yearly.map((p) => ({ years: p.years, v: p.endValue })))}
            />
          ))
          .reverse()}
      </HoverChart>
    </div>
  );
}
