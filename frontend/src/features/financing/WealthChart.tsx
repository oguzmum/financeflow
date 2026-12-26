import type { RepaymentScenario } from "../../api/types";
import { HoverChart, type HoverPoint, Legend } from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { balanceTicks } from "../projection/model";
import { formatAxis } from "../reports/model";
import { rateColor } from "../savings-plan/model";
import { SCENARIO_LABEL, moneyAt } from "./repaymentPlan";

const WIDTH = 760;
const HEIGHT = 240;
const LEFT = 64;
const RIGHT = 12;
const TOP = 12;
const BOTTOM = 214;

/** The money on accounts and in depots per month end, one line per scenario (WP-57). The table carries the values. */
export function WealthChart({
  scenarios,
  end,
}: {
  scenarios: readonly RepaymentScenario[];
  /** Index in the course where the financing ends and the new loan starts, marked with a line. */
  end?: number;
}) {
  const base = scenarios[0]!;
  const dates = base.course.map((p) => p.date);
  const at = (s: RepaymentScenario, index: number) => moneyAt(s.course[index]!);
  const ticks = balanceTicks(scenarios.flatMap((s) => dates.map((_, index) => at(s, index))));
  const lo = ticks[0]!;
  const hi = ticks.at(-1)!;
  const x = (index: number) =>
    LEFT + (index / Math.max(1, dates.length - 1)) * (WIDTH - LEFT - RIGHT);
  const y = (value: number) => BOTTOM - ((value - lo) / (hi - lo || 1)) * (BOTTOM - TOP);

  const years = dates.flatMap((date, index) =>
    index > 0 && date.slice(5, 7) === "01" ? [{ year: Number(date.slice(0, 4)), index }] : [],
  );
  const step = years.length > 20 ? 5 : years.length > 8 ? 2 : 1;

  const points: HoverPoint[] = dates.map((date, index) => ({
    x: x(index),
    title: index === 0 ? "Heute" : formatDate(date),
    rows: scenarios.map((s, n) => ({
      label: SCENARIO_LABEL[s.kind],
      value: formatAmount(cents(at(s, index))),
      color: rateColor(n),
    })),
    dots: scenarios.map((s, n) => ({ y: y(at(s, index)), color: rateColor(n) })),
  }));

  return (
    <>
      <HoverChart
        width={WIDTH}
        height={HEIGHT}
        top={TOP}
        bottom={BOTTOM}
        label={`Vermögen je Szenario bis ${formatDate(dates.at(-1)!)}`}
        points={points}
      >
        {ticks.map((tick) => (
          <g key={tick}>
            <line className="grid" x1={LEFT} x2={WIDTH - RIGHT} y1={y(tick)} y2={y(tick)} />
            <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
              {tick === 0 ? "0 €" : formatAxis(tick)}
            </text>
          </g>
        ))}
        {years
          .filter((_, n) => n % step === 0)
          .map(({ year, index }) => (
            <text key={year} className="axis" x={x(index)} y={HEIGHT - 6} textAnchor="middle">
              {year}
            </text>
          ))}
        {end !== undefined && (
          <line
            className="grid"
            x1={x(end)}
            x2={x(end)}
            y1={TOP}
            y2={BOTTOM}
            strokeDasharray="4 3"
          />
        )}
        {scenarios.map((s, n) => (
          <polyline
            key={s.kind}
            fill="none"
            stroke={rateColor(n)}
            strokeWidth={2}
            points={s.course
              .map((_, index) => `${x(index).toFixed(1)},${y(at(s, index)).toFixed(1)}`)
              .join(" ")}
          />
        ))}
      </HoverChart>
      <Legend
        items={scenarios.map((s, n) => ({ label: SCENARIO_LABEL[s.kind], color: rateColor(n) }))}
      />
    </>
  );
}
