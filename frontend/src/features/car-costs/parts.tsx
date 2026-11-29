import {
  BREAKDOWN_COLOR,
  type BreakdownLine,
  type Car,
  acquisitionText,
  breakdownLabel,
} from "./model";

export const ESTIMATE_NOTE =
  "Schätzung: Restwert, Verbrauch und Preise sind Annahmen. Entgangene Zinsen einfach verzinst, ohne Steuern.";

/** Stacked bar of the breakdown by cost type (chart palette, the same order everywhere). */
export function BreakdownBar({ lines, name }: { lines: readonly BreakdownLine[]; name?: string }) {
  const total = lines.reduce((sum, line) => sum + Math.max(0, line.amount), 0);
  const label = breakdownLabel(lines);
  return (
    <div
      className="ff-meter app-car-bar"
      role="img"
      aria-label={name ? `${name}: ${label}` : `Aufteilung: ${label}`}
    >
      {total > 0 &&
        lines
          .filter((line) => line.amount > 0)
          .map((line, index) => (
            <i
              key={`${line.kind}-${line.label}-${index}`}
              style={{
                width: `${(line.amount / total) * 100}%`,
                background: BREAKDOWN_COLOR[line.kind],
              }}
            />
          ))}
    </div>
  );
}

/** Badge "Standard" or "Eigenes Angebot: Finanzierung". */
export function AcquisitionTag({ car }: { car: Car }) {
  return (
    <span className={`ff-tag${car.keyFigures.standard ? "" : " app-car-tag--own"}`}>
      {acquisitionText(car)}
    </span>
  );
}
