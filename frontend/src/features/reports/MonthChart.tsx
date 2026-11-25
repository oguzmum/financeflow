import { formatAmount, monthName, monthShort } from "../../lib/format";
import { type MonthResult, axisTicks, formatAxis } from "./model";

const WIDTH = 760;
const HEIGHT = 220;
const LEFT = 56;
const BOTTOM = 196;
const TOP = 12;
const BAR = 16;

/**
 * Income and expenses per month as paired bars (WP-17 chart styles). The month table next to it carries the exact
 * numbers; each bar has a tooltip.
 */
export function MonthChart({ months, label }: { months: readonly MonthResult[]; label: string }) {
  const hasPlanned = months.some((m) => m.planned > 0);
  const ticks = axisTicks(Math.max(...months.flatMap((m) => [m.income, m.expense])));
  const max = ticks.at(-1)!;
  const y = (value: number) => BOTTOM - (Math.max(value, 0) / max) * (BOTTOM - TOP);
  const slot = (WIDTH - LEFT) / 12;

  return (
    <svg className="ff-chart" viewBox={`0 0 ${WIDTH} ${HEIGHT}`} role="img" aria-label={label}>
      {hasPlanned && (
        <defs>
          <pattern
            id="ff-planned-hatch"
            width="6"
            height="6"
            patternUnits="userSpaceOnUse"
            patternTransform="rotate(45)"
          >
            <rect width="6" height="6" className="hatch-bg" />
            <line x1="0" y1="0" x2="0" y2="6" className="hatch-line" />
          </pattern>
        </defs>
      )}
      {ticks.map((tick) => (
        <g key={tick}>
          <line className="grid" x1={LEFT} x2={WIDTH} y1={y(tick)} y2={y(tick)} />
          <text className="axis" x={LEFT - 8} y={y(tick) + 4} textAnchor="end">
            {formatAxis(tick)}
          </text>
        </g>
      ))}
      {months.map((m, index) => {
        const center = LEFT + slot * index + slot / 2;
        return (
          <g key={m.month}>
            <rect
              className="bar-income"
              x={center - BAR - 1}
              y={y(m.income)}
              width={BAR}
              height={BOTTOM - y(m.income)}
              rx={2}
            >
              <title>{`${monthName(m.month)}: Einnahmen ${formatAmount(m.income, "income")}`}</title>
            </rect>
            <rect
              className="bar-expense"
              x={center + 1}
              y={y(m.expense)}
              width={BAR}
              height={BOTTOM - y(m.expense)}
              rx={2}
            >
              <title>{`${monthName(m.month)}: Ausgaben ${formatAmount(m.expense, "expense")}`}</title>
            </rect>
            {m.planned > 0 && (
              // WP-48: the planned wishlist part sits on top of the bar, hatched
              <rect
                className="bar-planned"
                data-testid={`planned-bar-${m.month}`}
                x={center + 1}
                y={y(m.expense)}
                width={BAR}
                height={y(m.expense - m.planned) - y(m.expense)}
                fill="url(#ff-planned-hatch)"
              >
                <title>{`${monthName(m.month)}: davon Wunschliste geplant ${formatAmount(m.planned, "expense")}`}</title>
              </rect>
            )}
            <text className="axis" x={center} y={HEIGHT - 6} textAnchor="middle">
              {monthShort(m.month)}
            </text>
          </g>
        );
      })}
    </svg>
  );
}
