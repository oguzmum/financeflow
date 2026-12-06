import { Link } from "react-router";
import { ROUTES } from "./navigation";
import { useCaptureEnabled } from "./systemInfo";

/**
 * On the standing order and financing pages while capture is off (WP-53 Q19): they are planning data only and book
 * nothing, because Money Manager delivers these bookings.
 */
export function PlanningOnlyNotice() {
  const capture = useCaptureEnabled();
  if (capture) return null;
  return (
    <p className="text-small app-so-info" role="note">
      Die Buchungen kommen gerade aus Money Manager. Daueraufträge und Finanzierungen sind deshalb
      nur Planung: Sie buchen nichts, zählen aber in Monatsübersicht und Prognose. Die Erfassung
      lässt sich unter <Link to={ROUTES.import}>Import</Link> einschalten.
    </p>
  );
}
