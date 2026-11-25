import { formatAmount } from "../../lib/format";
import { cents } from "../../lib/money";
import { PLANNED_LEGEND, type ReportPlanned } from "./model";

/**
 * "Wunschliste einrechnen" (WP-48): switches the planned wishlist line and its share of the totals on or off. The
 * state lives in the URL (`useReportParams`), so overview and expenses share it.
 */
export function PlannedToggle({
  checked,
  onChange,
}: {
  checked: boolean;
  onChange: (checked: boolean) => void;
}) {
  return (
    <label className="app-planned-toggle">
      <input
        type="checkbox"
        checked={checked}
        onChange={(event) => onChange(event.target.checked)}
      />
      Wunschliste einrechnen
    </label>
  );
}

/** "davon 420,00 € Wunschliste geplant" under a total that includes the planned line. */
export function PlannedShare({ planned }: { planned: ReportPlanned }) {
  return (
    <span className="text-small ff-muted app-planned-share">
      davon <span className="app-planned">{formatAmount(cents(planned.amount))}</span> Wunschliste
      geplant
    </span>
  );
}

/** Legend for the marking of values that include the planned line. */
export function PlannedLegend() {
  return (
    <p className="text-small ff-muted app-planned-legend">
      <span className="app-planned" aria-hidden="true">
        1.234,00
      </span>{" "}
      {PLANNED_LEGEND}: kursiv und gestrichelt unterstrichen sind Werte, die die offenen Wünsche
      enthalten. Es entsteht keine Buchung.
    </p>
  );
}
