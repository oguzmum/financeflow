import type { ReactNode } from "react";

type CardProps = {
  title?: string;
  /** Right side of the head, e.g. "Stand 15.11.2026" or a ghost link. */
  meta?: ReactNode;
  className?: string;
  children?: ReactNode;
};

/** Card (WP-17), with an optional head (title + meta). */
export function Card({ title, meta, className, children }: CardProps) {
  return (
    <article className={["ff-card", className].filter(Boolean).join(" ")}>
      {(title || meta) && (
        <div className="ff-card__head">
          {title && <h2 className="ff-card__title">{title}</h2>}
          {meta && <span className="ff-card__meta">{meta}</span>}
        </div>
      )}
      {children}
    </article>
  );
}

type MeterPart = { value: number; color: string; label: string };

/** Stacked meter (WP-17), e.g. fixed vs. variable. Values are any non-negative numbers (shares are computed). */
export function Meter({ parts, label }: { parts: readonly MeterPart[]; label: string }) {
  const total = parts.reduce((sum, part) => sum + Math.max(0, part.value), 0);
  return (
    <div className="ff-meter" role="img" aria-label={label}>
      {total > 0 &&
        parts.map((part) => (
          <i
            key={part.label}
            style={{ width: `${(Math.max(0, part.value) / total) * 100}%`, background: part.color }}
          />
        ))}
    </div>
  );
}

/**
 * Chart legend (WP-17). `color` is a CSS value, normally a token like `var(--income)`; `hatched` draws the swatch
 * striped, for a planned part of a bar (WP-48).
 */
export function Legend({
  items,
}: {
  items: readonly { label: string; color: string; hatched?: boolean }[];
}) {
  return (
    <div className="ff-legend">
      {items.map((item) => (
        <span key={item.label}>
          <i
            className={item.hatched ? "ff-legend__hatched" : undefined}
            style={item.hatched ? { color: item.color } : { background: item.color }}
          />
          {item.label}
        </span>
      ))}
    </div>
  );
}
