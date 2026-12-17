import type { FinancingPayment } from "../../api/types";
import { HoverChart, type HoverPoint, type HoverRow } from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { balanceTicks } from "../projection/model";
import { formatAxis } from "../reports/model";
import { debtPoints } from "./model";

const WIDTH = 760;
const HEIGHT = 220;
const LEFT = 64;
const RIGHT = 12;
const TOP = 12;
const BOTTOM = 194;

const DAY = 86_400_000;

/**
 * Remaining debt over the whole term (WP-42 detail): a step-free line through the balance after every payment, the
 * part computed with an assumed follow-up rate dashed, a marker for today. The schedule table carries the numbers.
 */
export function DebtChart({
  principal,
  firstDueDate,
  rows,
  today,
}: {
  principal: number;
  firstDueDate: string;
  rows: readonly FinancingPayment[];
  today: string;
}) {
  const points = debtPoints(principal, firstDueDate, rows);
  const time = (iso: string) => Date.parse(`${iso}T00:00:00Z`) / DAY;
  const t0 = time(points[0]!.date);
  const t1 = Math.max(time(points.at(-1)!.date), t0 + 1);
  const ticks = balanceTicks([0, ...points.map((p) => p.remaining)]);
  const hi = ticks.at(-1)!;
  const lo = ticks[0]!;
  const x = (iso: string) => LEFT + ((time(iso) - t0) / (t1 - t0)) * (WIDTH - LEFT - RIGHT);
  const y = (value: number) => BOTTOM - ((value - lo) / (hi - lo || 1)) * (BOTTOM - TOP);
  const xy = (p: { date: string; remaining: number }) =>
    `${x(p.date).toFixed(1)},${y(p.remaining).toFixed(1)}`;

  // The assumed part starts at the last fixed point, so the two lines meet
  const firstAssumed = points.findIndex((p) => p.assumed);
  const fixed = firstAssumed < 0 ? points : points.slice(0, firstAssumed);
  const assumed = firstAssumed < 0 ? [] : points.slice(Math.max(0, firstAssumed - 1));
  const todayX = time(today) >= t0 && time(today) <= t1 ? x(today) : undefined;

  const startYear = Number(points[0]!.date.slice(0, 4));
  const endYear = Number(points.at(-1)!.date.slice(0, 4));
  const span = endYear - startYear;
  const step = span > 20 ? 5 : span > 8 ? 2 : 1;
  const years: number[] = [];
  for (let year = startYear + 1; year <= endYear; year += step) years.push(year);

  const label = `Restschuld von ${formatAmount(cents(principal))} am ${formatDate(firstDueDate)} bis 0 € am ${formatDate(points.at(-1)!.date)}${firstAssumed >= 0 ? ", ab " + formatDate(points[firstAssumed]!.date) + " mit angenommenem Anschlusszins (gestrichelt)" : ""}`;

  const amount = (value: number) => formatAmount(cents(value));
  const hover: HoverPoint[] = points.map((p, index) => {
    const row = index === 0 ? undefined : rows[index - 1]!;
    const lines: HoverRow[] = [
      { label: "Restschuld", value: amount(p.remaining), color: "var(--accent)" },
    ];
    if (row) {
      lines.push(
        { label: row.kind === "extra" ? "Sondertilgung" : "Rate", value: amount(row.payment) },
        { label: "davon Zinsen", value: amount(row.interest), muted: true },
        { label: "davon Tilgung", value: amount(row.principal), muted: true },
      );
      if (row.assumed) lines.push({ label: "Anschlusszins", value: "angenommen", muted: true });
    }
    return {
      x: x(p.date),
      title: row ? formatDate(p.date) : `Start ${formatDate(p.date)}`,
      rows: lines,
      dots: [{ y: y(p.remaining) }],
    };
  });

  return (
    <HoverChart
      className="ff-chart app-fin-chart"
      width={WIDTH}
      height={HEIGHT}
      top={TOP}
      bottom={BOTTOM}
      label={label}
      points={hover}
    >
      {ticks.map((tick) => (
        <g key={tick}>
          <line className="grid" x1={LEFT} x2={WIDTH - RIGHT} y1={y(tick)} y2={y(tick)} />
          <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
            {tick === 0 ? "0 €" : formatAxis(tick)}
          </text>
        </g>
      ))}
      {todayX !== undefined && (
        <g>
          <line className="app-fin-chart__today" x1={todayX} x2={todayX} y1={TOP} y2={BOTTOM} />
          <text className="axis" x={todayX + 4} y={TOP + 10}>
            heute
          </text>
        </g>
      )}
      <polyline className="app-line-current" points={fixed.map(xy).join(" ")} />
      {assumed.length > 1 && (
        <polyline
          className="app-line-current app-fin-chart__assumed"
          data-testid="assumed-line"
          points={assumed.map(xy).join(" ")}
        />
      )}
      {points
        .filter((p) => p.extra)
        .map((p) => (
          <circle
            key={`x-${p.date}`}
            className="app-fin-chart__extra"
            cx={x(p.date)}
            cy={y(p.remaining)}
            r={4}
          />
        ))}
      {years.map((year) => {
        const at = x(`${year}-01-01`);
        return (
          <text key={year} className="axis" x={at} y={HEIGHT - 6} textAnchor="middle">
            {year}
          </text>
        );
      })}
    </HoverChart>
  );
}
