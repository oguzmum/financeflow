import { formatAmount, monthShort } from "../../lib/format";
import { cents } from "../../lib/money";
import { balanceTicks, monthLabel } from "../projection/model";
import { formatAxis } from "../reports/model";
import { polyline } from "../statistics/model";
import type { BalanceHistory } from "./model";

const WIDTH = 760;
const HEIGHT = 230;
const LEFT = 64;
const RIGHT = 12;
const TOP = 12;
const BOTTOM = 204;

/**
 * Month-end balances (WP-43), from the month end before the range to today. One account or a sum: a line;
 * Gesamtvermögen: stacked areas Liquide / Depots with the total as a line (same look as the projection). Below 0 the
 * chart is shaded and every negative month end gets a marker. The table below carries the exact numbers.
 */
export function BalanceChart({ history, label }: { history: BalanceHistory; label: string }) {
  const { months } = history;
  const stacked = history.group === "total";
  const opening = history.openingBalance ?? 0;
  const ends = [opening, ...months.map((m) => m.endBalance)];
  // WP-49: with valuations the main line is the market value, the booked balance a dashed line
  const market = history.hasMarketValue;
  const values = market
    ? [history.openingMarketValue ?? opening, ...months.map((m) => m.marketValue ?? m.endBalance)]
    : ends;
  const ticks = balanceTicks(market ? [...ends, ...values] : ends);
  const lo = ticks[0]!;
  const hi = ticks.at(-1)!;
  const y = (value: number) => BOTTOM - ((value - lo) / (hi - lo)) * (BOTTOM - TOP);
  const x = (index: number) => LEFT + ((WIDTH - LEFT - RIGHT) / Math.max(months.length, 1)) * index;
  const [line = ""] = polyline(values, x, y);
  const [booked = ""] = market ? polyline(ends, x, y) : [];
  const every = Math.ceil(ends.length / 13);
  const openingYear = Number((history.openingDate ?? "").slice(0, 4));
  const openingMonth = Number((history.openingDate ?? "").slice(5, 7));

  let areas = null;
  if (stacked) {
    const liquid = [history.openingLiquid ?? 0, ...months.map((m) => m.liquid ?? 0)];
    const top = liquid.map((value, index) => `${x(index).toFixed(1)},${y(value).toFixed(1)}`);
    const totals = values.map((value, index) => `${x(index).toFixed(1)},${y(value).toFixed(1)}`);
    const zero = y(0).toFixed(1);
    areas = (
      <>
        <polygon
          className="app-prj-area-liquid"
          points={[
            `${x(0).toFixed(1)},${zero}`,
            ...top,
            `${x(ends.length - 1).toFixed(1)},${zero}`,
          ].join(" ")}
        />
        <polygon
          className="app-prj-area-brokerage"
          points={[...totals, ...top.slice().reverse()].join(" ")}
        />
      </>
    );
  }

  const axisLabel = (index: number): string => {
    if (index === 0) return `${monthShort(openingMonth)} ${String(openingYear).slice(2)}`;
    const m = months[index - 1]!;
    if (m.current) return "heute";
    return m.month === 1 ? `${monthShort(1)} ${String(m.year).slice(2)}` : monthShort(m.month);
  };

  return (
    <svg className="ff-chart" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} role="img" aria-label={label}>
      {lo < 0 && (
        <rect
          className="app-prj-negative-zone"
          x={LEFT}
          y={y(0)}
          width={WIDTH - LEFT - RIGHT}
          height={BOTTOM - y(0)}
        />
      )}
      {ticks.map((tick) => (
        <g key={tick}>
          <line
            className={tick === 0 ? "app-prj-zero" : "grid"}
            x1={LEFT}
            x2={WIDTH - RIGHT}
            y1={y(tick)}
            y2={y(tick)}
          />
          <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
            {tick === 0 ? "0 €" : formatAxis(tick)}
          </text>
        </g>
      ))}
      {areas}
      {market && (
        <polyline className="app-line-previous" data-testid="booked-line" points={booked} />
      )}
      <polyline className={stacked ? "app-line-moving" : "app-line-current"} points={line} />
      {!stacked &&
        months.length <= 60 &&
        values.map((value, index) => (
          <circle key={index} className="app-line-end" cx={x(index)} cy={y(value)} r={3}>
            <title>
              {`${index === 0 ? "Vorher" : monthLabel(months[index - 1]!)}: ${formatAmount(cents(value))}`}
            </title>
          </circle>
        ))}
      {months.map(
        (m, index) =>
          m.endBalance < 0 && (
            <circle
              key={`neg-${index}`}
              className="app-prj-negative-dot"
              data-testid="negative-marker"
              cx={x(index + 1)}
              cy={y(m.endBalance)}
              r={4.5}
            >
              <title>{`${monthLabel(m)}: ${formatAmount(cents(m.endBalance))}`}</title>
            </circle>
          ),
      )}
      {ends.map(
        (_, index) =>
          (index % every === 0 || index === ends.length - 1) &&
          (index === ends.length - 1 || ends.length - 1 - index >= every / 2) && (
            <text
              key={`l-${index}`}
              className="axis"
              x={x(index)}
              y={HEIGHT - 6}
              textAnchor={index === 0 ? "start" : index === ends.length - 1 ? "end" : "middle"}
            >
              {axisLabel(index)}
            </text>
          ),
      )}
    </svg>
  );
}
