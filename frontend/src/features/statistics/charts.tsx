import { HoverChart, type HoverPoint, type HoverRow } from "../../components";
import { formatAmount, monthName, monthShort } from "../../lib/format";
import { cents } from "../../lib/money";
import { axisTicks, formatAxis } from "../reports/model";
import { type TrendMonth, polyline } from "./model";

const WIDTH = 760;
const HEIGHT = 220;
const LEFT = 56;
const RIGHT = 12;
const BOTTOM = 196;
const TOP = 12;

function scale(max: number) {
  const ticks = axisTicks(max);
  const top = ticks.at(-1)!;
  const y = (value: number) => BOTTOM - (Math.max(value, 0) / top) * (BOTTOM - TOP);
  return { ticks, y };
}

function Grid({ ticks, y }: { ticks: number[]; y: (value: number) => number }) {
  return ticks.map((tick) => (
    <g key={tick}>
      <line className="grid" x1={LEFT} x2={WIDTH - RIGHT} y1={y(tick)} y2={y(tick)} />
      <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
        {formatAxis(tick)}
      </text>
    </g>
  ));
}

/**
 * Monthly totals of Y (solid) and Y−1 (dashed) in one chart (WP-44). Months of the running year after the current one
 * are left out. The table below carries the exact numbers.
 */
export function YearLines({
  current,
  previous,
  year,
  label,
}: {
  current: readonly number[];
  previous: readonly number[];
  /** The year of `current`; `previous` is the year before. */
  year: number;
  label: string;
}) {
  const { ticks, y } = scale(Math.max(0, ...current, ...previous));
  const x = (index: number) => LEFT + ((WIDTH - LEFT - RIGHT) / 11) * index;
  const [previousLine = ""] = polyline(previous, x, y);
  const [currentLine = ""] = polyline(current, x, y);
  const last = current.length - 1;
  const hover: HoverPoint[] = Array.from({ length: 12 }, (_, index) => {
    const now = current[index];
    const before = previous[index];
    const rows: HoverRow[] = [];
    const dots: { y: number; color?: string }[] = [];
    if (now !== undefined) {
      rows.push({ label: String(year), value: formatAmount(cents(now)), color: "var(--accent)" });
      dots.push({ y: y(now) });
    }
    if (before !== undefined) {
      rows.push({
        label: String(year - 1),
        value: formatAmount(cents(before)),
        color: "var(--ink-muted)",
        dashed: true,
      });
      dots.push({ y: y(before), color: "var(--ink-muted)" });
    }
    if (now !== undefined && before !== undefined) {
      rows.push({
        label: "Differenz",
        value: formatAmount(cents(now - before), "neutral", true),
        muted: true,
      });
    }
    return { x: x(index), title: monthName(index + 1), rows, dots };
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
      <Grid ticks={ticks} y={y} />
      <polyline className="app-line-previous" points={previousLine} />
      <polyline className="app-line-current" points={currentLine} />
      {last >= 0 && <circle className="app-line-end" cx={x(last)} cy={y(current[last]!)} r={3.5} />}
      {Array.from({ length: 12 }, (_, index) => (
        <text key={index} className="axis" x={x(index)} y={HEIGHT - 6} textAnchor="middle">
          {monthShort(index + 1)}
        </text>
      ))}
    </HoverChart>
  );
}

/**
 * Monthly sums as bars and the moving 12-month average as a line (WP-44). Each bar opens the drill-down of its month;
 * the running month is drawn as an outline.
 */
export function TrendBars({
  months,
  label,
  barClass,
  onMonth,
}: {
  months: readonly TrendMonth[];
  label: string;
  barClass: string;
  onMonth: (month: TrendMonth) => void;
}) {
  const { ticks, y } = scale(Math.max(0, ...months.flatMap((m) => [m.sum, m.movingAverage ?? 0])));
  const slot = (WIDTH - LEFT - RIGHT) / Math.max(months.length, 1);
  const bar = Math.max(1, Math.min(24, slot * 0.7));
  const center = (index: number) => LEFT + slot * index + slot / 2;
  const lines = polyline(
    months.map((m) => m.movingAverage),
    center,
    y,
  );
  // At most ~12 axis labels: every n-th month, January preferred for long ranges
  const every = Math.ceil(months.length / 12);
  const labelled = (m: TrendMonth, index: number) =>
    months.length <= 12 ? true : every >= 12 ? m.month === 1 : index % every === 0;

  const hover: HoverPoint[] = months.map((m, index) => {
    const rows: HoverRow[] = [{ label: "Summe", value: formatAmount(cents(m.sum)) }];
    const dots: { y: number; color?: string }[] = [];
    if (m.movingAverage !== undefined && m.movingAverage !== null) {
      rows.push({
        label: "Ø 12 Monate",
        value: formatAmount(cents(m.movingAverage)),
        color: "var(--ink)",
      });
      dots.push({ y: y(m.movingAverage), color: "var(--ink)" });
    }
    return {
      x: center(index),
      title: `${monthName(m.month)} ${m.year}${m.current ? " (laufend)" : ""}`,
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
      <Grid ticks={ticks} y={y} />
      {months.map((m, index) => {
        const text = `${monthName(m.month)} ${m.year}: ${formatAmount(cents(m.sum))}${m.current ? " (laufend)" : ""}`;
        const height = Math.max(BOTTOM - y(m.sum), m.sum > 0 ? 1 : 0);
        return (
          <g
            key={`${m.year}-${m.month}`}
            className="app-trend-bar"
            role="button"
            tabIndex={0}
            aria-label={text}
            onClick={() => onMonth(m)}
            onKeyDown={(event) => {
              if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                onMonth(m);
              }
            }}
          >
            <rect
              className="app-trend-bar__hit"
              x={center(index) - slot / 2}
              y={TOP}
              width={slot}
              height={BOTTOM - TOP}
            />
            <rect
              className={m.current ? `${barClass} app-trend-bar--current` : barClass}
              x={center(index) - bar / 2}
              y={BOTTOM - height}
              width={bar}
              height={height}
              rx={2}
            />
          </g>
        );
      })}
      {lines.map((points) => (
        <polyline key={points} className="app-line-moving" points={points} />
      ))}
      {months.map(
        (m, index) =>
          labelled(m, index) && (
            <text
              key={`l-${m.year}-${m.month}`}
              className="axis"
              x={center(index)}
              y={HEIGHT - 6}
              textAnchor="middle"
            >
              {m.month === 1 || index === 0
                ? `${monthShort(m.month)} ${String(m.year).slice(2)}`
                : monthShort(m.month)}
            </text>
          ),
      )}
    </HoverChart>
  );
}
