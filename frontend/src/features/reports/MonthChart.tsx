import { HoverChart, type HoverPoint, type HoverRow } from "../../components";
import { formatAmount, monthName, monthShort } from "../../lib/format";
import { type MonthResult, axisTicks, formatAxis } from "./model";
import type { YearResult } from "./period";
import { type Cents, cents } from "../../lib/money";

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
export function MonthChart({
  months,
  year,
  label,
}: {
  months: readonly MonthResult[];
  year: number;
  label: string;
}) {
  return (
    <PairBars
      label={label}
      slots={months.map((m) => ({
        key: m.month,
        short: monthShort(m.month),
        name: `${monthName(m.month)} ${year}`,
        income: m.income,
        expense: m.expense,
        planned: m.planned,
      }))}
    />
  );
}

/** Income and expenses per year of a period (WP-54), same chart style. */
export function YearChart({ years, label }: { years: readonly YearResult[]; label: string }) {
  return (
    <PairBars
      label={label}
      slots={years.map((y) => ({
        key: y.year,
        // many years: only every second label (and always the last) so they don't collide
        short:
          years.length > 12 && (years.length - 1 - years.indexOf(y)) % 2 === 1
            ? ""
            : String(y.year),
        name: y.current ? `${y.year} (laufend)` : String(y.year),
        income: y.income,
        expense: y.expense,
        planned: cents(0),
      }))}
    />
  );
}

type Slot = {
  key: number;
  short: string;
  name: string;
  income: Cents;
  expense: Cents;
  planned: Cents;
};

function PairBars({ slots, label }: { slots: readonly Slot[]; label: string }) {
  const months = slots;
  const hasPlanned = months.some((m) => m.planned > 0);
  const ticks = axisTicks(Math.max(...months.flatMap((m) => [m.income, m.expense])));
  const max = ticks.at(-1)!;
  const y = (value: number) => BOTTOM - (Math.max(value, 0) / max) * (BOTTOM - TOP);
  const slot = (WIDTH - LEFT) / Math.max(months.length, 1);
  const bar = Math.min(BAR, slot / 2 - 3);
  const hover: HoverPoint[] = months.map((m, index) => {
    const rows: HoverRow[] = [
      { label: "Einnahmen", value: formatAmount(m.income, "income"), color: "var(--income)" },
      { label: "Ausgaben", value: formatAmount(m.expense, "expense"), color: "var(--expense)" },
    ];
    if (m.planned > 0) {
      rows.push({
        label: "davon Wunschliste geplant",
        value: formatAmount(m.planned, "expense"),
        muted: true,
      });
    }
    rows.push({
      label: "Saldo",
      value: formatAmount(cents(m.income - m.expense), "neutral", true),
    });
    return { x: LEFT + slot * index + slot / 2, title: m.name, rows };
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
          <g key={m.key}>
            <rect
              className="bar-income"
              x={center - bar - 1}
              y={y(m.income)}
              width={bar}
              height={BOTTOM - y(m.income)}
              rx={2}
            />
            <rect
              className="bar-expense"
              x={center + 1}
              y={y(m.expense)}
              width={bar}
              height={BOTTOM - y(m.expense)}
              rx={2}
            />
            {m.planned > 0 && (
              // WP-48: the planned wishlist part sits on top of the bar, hatched
              <rect
                className="bar-planned"
                data-testid={`planned-bar-${m.key}`}
                x={center + 1}
                y={y(m.expense)}
                width={bar}
                height={y(m.expense - m.planned) - y(m.expense)}
                fill="url(#ff-planned-hatch)"
              />
            )}
            <text className="axis" x={center} y={HEIGHT - 6} textAnchor="middle">
              {m.short}
            </text>
          </g>
        );
      })}
    </HoverChart>
  );
}
