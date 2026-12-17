import { type PointerEvent, type ReactNode, useState } from "react";

export type HoverRow = {
  label: string;
  value: string;
  /** Swatch colour (CSS value); without one the row has no swatch. */
  color?: string;
  /** Dashed swatch, for dashed lines. */
  dashed?: boolean;
  muted?: boolean;
};

/** One hover position of a chart: where it sits on the x axis, what the tooltip says, which marks to highlight. */
export type HoverPoint = {
  /** x in viewBox units */
  x: number;
  title: string;
  rows: readonly HoverRow[];
  /** Marker circles at this position (viewBox y), highlighted while hovered. */
  dots?: readonly { y: number; color?: string }[];
};

/**
 * An SVG chart with a hover tooltip: moving the pointer over it (or tapping on a phone) snaps to the nearest point,
 * draws a guide line with markers and shows month, year and the amounts in a box. The tooltip is decoration only
 * (aria-hidden); every chart keeps its aria-label and its table with the exact numbers.
 */
export function HoverChart({
  width,
  height,
  top,
  bottom,
  label,
  className = "ff-chart",
  points,
  children,
}: {
  width: number;
  height: number;
  /** Plot area, for the guide line. */
  top: number;
  bottom: number;
  label: string;
  className?: string;
  points: readonly HoverPoint[];
  children: ReactNode;
}) {
  const [active, setActive] = useState<number>();
  const point = active === undefined ? undefined : points[active];

  const track = (event: PointerEvent<SVGSVGElement>) => {
    const box = event.currentTarget.getBoundingClientRect();
    if (box.width === 0 || points.length === 0) return;
    const at = ((event.clientX - box.left) / box.width) * width;
    const first = points[0]!.x;
    const last = points.at(-1)!.x;
    const slack = points.length > 1 ? Math.abs(last - first) / (points.length - 1) : 24;
    if (at < Math.min(first, last) - slack || at > Math.max(first, last) + slack) {
      setActive(undefined);
      return;
    }
    let best = 0;
    for (let index = 1; index < points.length; index++) {
      if (Math.abs(points[index]!.x - at) < Math.abs(points[best]!.x - at)) best = index;
    }
    setActive(best);
  };

  const flip = point !== undefined && point.x > width * 0.6;

  return (
    <div className="ff-chart-hover">
      <svg
        className={className}
        viewBox={`0 0 ${width} ${height}`}
        role="img"
        aria-label={label}
        onPointerMove={track}
        onPointerDown={track}
        onPointerLeave={(event) => {
          if (event.pointerType === "mouse") setActive(undefined);
        }}
      >
        {children}
        {point && (
          <g className="ff-chart-hover__marks" data-testid="chart-hover-marks">
            <line
              className="ff-chart-hover__guide"
              x1={point.x}
              x2={point.x}
              y1={top}
              y2={bottom}
            />
            {point.dots?.map((dot, index) => (
              <circle
                key={index}
                className="ff-chart-hover__dot"
                cx={point.x}
                cy={dot.y}
                r={4.5}
                style={dot.color ? { stroke: dot.color } : undefined}
              />
            ))}
          </g>
        )}
      </svg>
      {point && (
        <div
          className={flip ? "ff-chart-tip ff-chart-tip--left" : "ff-chart-tip"}
          role="tooltip"
          aria-hidden="true"
          style={{ left: `${(point.x / width) * 100}%`, top: `${(top / height) * 100}%` }}
        >
          <div className="ff-chart-tip__title">{point.title}</div>
          {point.rows.map((row) => (
            <div
              key={row.label}
              className={
                row.muted ? "ff-chart-tip__row ff-chart-tip__row--muted" : "ff-chart-tip__row"
              }
            >
              <span className="ff-chart-tip__label">
                {row.color && (
                  <i
                    className={row.dashed ? "ff-chart-tip__swatch--dashed" : undefined}
                    style={row.dashed ? { borderColor: row.color } : { background: row.color }}
                  />
                )}
                {row.label}
              </span>
              <span className="ff-chart-tip__value">{row.value}</span>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
