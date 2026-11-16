import type { ReactNode } from "react";
import type { components } from "../api/schema";

type BookingKind = components["schemas"]["BookingKind"];
type CostType = components["schemas"]["CostType"];

export const KIND_LABEL: Record<BookingKind, string> = {
  income: "Einnahme",
  expense: "Ausgabe",
  transfer: "Umbuchung",
  correction: "Saldokorrektur",
};

/** Booking kind badge (WP-17). */
export function KindBadge({ kind }: { kind: BookingKind }) {
  return <span className={`ff-kind ff-kind--${kind}`}>{KIND_LABEL[kind]}</span>;
}

type CategoryChipProps = {
  main: string;
  sub?: string;
  costType?: CostType;
  /** Makes the chip a toggle button (capture: most-used categories). */
  onClick?: () => void;
  pressed?: boolean;
};

/** Category chip (WP-17): "Main › Sub", dot = fixed (accent) or variable (grey). */
export function CategoryChip({ main, sub, costType, onClick, pressed }: CategoryChipProps) {
  const className = `ff-chip${costType === "fixed" ? " ff-chip--fixed" : ""}`;
  const title = sub ? `${main} › ${sub}` : main;
  const content = (
    <>
      {costType && <span className="ff-chip__dot" aria-hidden="true" />}
      <span>{main}</span>
      {sub && <span className="ff-chip__sub">{sub}</span>}
    </>
  );
  if (onClick) {
    return (
      <button
        type="button"
        className={className}
        title={title}
        aria-pressed={pressed}
        onClick={onClick}
      >
        {content}
      </button>
    );
  }
  return (
    <span className={className} title={title}>
      {content}
    </span>
  );
}

/** Small outlined tag, e.g. "geschlossen", "archiviert". */
export function Tag({ children }: { children: ReactNode }) {
  return <span className="ff-tag">{children}</span>;
}
