import { HoverChart, type HoverPoint, type HoverRow } from "../../components";
import { formatAmount, monthName, monthShort } from "../../lib/format";
import { cents } from "../../lib/money";
import { formatAxis } from "../reports/model";
import { polyline } from "../statistics/model";
import { type Projection, balanceTicks, dayMonth, partBalance } from "./model";

const WIDTH = 760;
const HEIGHT = 230;
const LEFT = 64;
const RIGHT = 12;
const TOP = 12;
const BOTTOM = 204;

/**
 * Month-end balances from today to the horizon end (WP-41). One account or a sum: a line, plus the lowest balance
 * per month dashed. Gesamtvermögen: stacked areas Liquide / Depots with the total as a line. Below 0 the chart is
 * shaded and every month whose lowest balance is negative gets a marker. The table below carries the exact numbers.
 */
export function ProjectionChart({ projection, label }: { projection: Projection; label: string }) {
  const { months } = projection;
  const stacked = projection.group === "total";
  const ends = [projection.startBalance, ...months.map((m) => m.endBalance)];
  const lows = months.map((m) => m.lowestBalance);
  const ticks = balanceTicks([...ends, ...lows]);
  const lo = ticks[0]!;
  const hi = ticks.at(-1)!;
  const y = (value: number) => BOTTOM - ((value - lo) / (hi - lo)) * (BOTTOM - TOP);
  const x = (index: number) => LEFT + ((WIDTH - LEFT - RIGHT) / Math.max(months.length, 1)) * index;
  const [line = ""] = polyline(ends, x, y);
  const [lowLine = ""] = polyline([undefined, ...lows], x, y);
  const lowest = months.reduce(
    (min, m) => (m.lowestBalance < min.lowestBalance ? m : min),
    months[0]!,
  );
  const lowestIndex = months.indexOf(lowest) + 1;

  // At most ~12 axis labels: every n-th month
  const every = Math.ceil(months.length / 12);

  const liquid = [partBalance(projection, "liquid", "start"), ...months.map((m) => m.liquid ?? 0)];

  let areas = null;
  if (stacked) {
    const top = liquid.map((value, index) => `${x(index).toFixed(1)},${y(value).toFixed(1)}`);
    const totals = ends.map((value, index) => `${x(index).toFixed(1)},${y(value).toFixed(1)}`);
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

  const amount = (value: number) => formatAmount(cents(value));
  const hover: HoverPoint[] = ends.map((value, index) => {
    const m = index === 0 ? undefined : months[index - 1]!;
    const rows: HoverRow[] = stacked
      ? [
          { label: "Gesamt", value: amount(value) },
          { label: "Liquide", value: amount(liquid[index]!), color: "var(--accent)" },
          { label: "Depots", value: amount(value - liquid[index]!), color: "var(--transfer)" },
        ]
      : [{ label: "Kontostand", value: amount(value), color: "var(--accent)" }];
    const dots = [{ y: y(value) }];
    if (m) {
      if (!stacked) {
        rows.push({
          label: `Tiefststand (${dayMonth(m.lowestDate)})`,
          value: amount(m.lowestBalance),
          color: "var(--ink-muted)",
          dashed: true,
        });
        dots.push({ y: y(m.lowestBalance) });
      }
      rows.push(
        { label: "Eingänge", value: formatAmount(cents(m.inflows), "neutral", true), muted: true },
        { label: "Ausgänge", value: amount(m.outflows), muted: true },
      );
    }
    if (stacked) dots.push({ y: y(liquid[index]!) });
    return {
      x: x(index),
      title: m ? `${monthName(m.month)} ${m.year}` : "Heute",
      rows,
      dots,
    };
  });

  return (
    <HoverChart
      width={WIDTH}
      height={HEIGHT}
      top={TOP}
      bottom={BOTTOM}
      label={label}
      points={hover}
    >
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
      {!stacked && <polyline className="app-prj-low" points={lowLine} />}
      <polyline className={stacked ? "app-line-moving" : "app-line-current"} points={line} />
      {!stacked &&
        ends.map((value, index) => (
          <circle key={index} className="app-line-end" cx={x(index)} cy={y(value)} r={3} />
        ))}
      {months.map(
        (m, index) =>
          m.lowestBalance < 0 && (
            <circle
              key={`neg-${index}`}
              className="app-prj-negative-dot"
              data-testid="negative-marker"
              cx={x(index + 1)}
              cy={y(m.lowestBalance)}
              r={4.5}
            />
          ),
      )}
      {lowest && lowest.lowestBalance >= 0 && (
        <circle
          className="app-prj-lowest"
          cx={x(lowestIndex)}
          cy={y(lowest.lowestBalance)}
          r={4.5}
        />
      )}
      <text className="axis" x={x(0)} y={HEIGHT - 6} textAnchor="middle">
        heute
      </text>
      {months.map(
        (m, index) =>
          (index + 1) % every === 0 && (
            <text
              key={`l-${index}`}
              className="axis"
              x={x(index + 1)}
              y={HEIGHT - 6}
              textAnchor="middle"
            >
              {m.month === 1 ? `${monthShort(1)} ${String(m.year).slice(2)}` : monthShort(m.month)}
            </text>
          ),
      )}
    </HoverChart>
  );
}
