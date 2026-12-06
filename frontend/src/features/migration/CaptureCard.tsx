import { useCaptureEnabled, useSetCaptureEnabled, useSystemInfo } from "../../app/systemInfo";
import { Card } from "../../components";
import { errorMessage } from "../../api/errors";
import { formatDate } from "../../lib/format";

/**
 * The capture toggle (WP-53, PLAN-2026-12 Q20): a switch stored in the database. Off while Money Manager is the source
 * of the bookings; on brings back capture, edit and delete and lets standing orders and financings book from today.
 */
export function CaptureCard() {
  const info = useSystemInfo();
  const enabled = useCaptureEnabled();
  const change = useSetCaptureEnabled();
  const since = info.data?.capture.enabledSince;

  return (
    <Card title="Buchungen in FinanceFlow" className="app-capture-card">
      <label className="app-check">
        <input
          type="checkbox"
          role="switch"
          checked={enabled}
          disabled={!info.data || change.isPending}
          onChange={(event) => change.mutate(event.target.checked)}
        />
        Buchungen in FinanceFlow erfassen
      </label>
      {enabled ? (
        <p className="text-small ff-muted app-hint">
          An{since && ` seit ${formatDate(since)}`}: Buchungen lassen sich erfassen, ändern und
          löschen, Daueraufträge und Finanzierungen buchen ab diesem Tag. Ein Import ersetzt
          trotzdem alle Buchungen seines Zeitraums, auch die hier erfassten.
        </p>
      ) : (
        <p className="text-small ff-muted app-hint">
          Aus: Die Buchungen kommen nur aus Money Manager. Erfassen, Ändern und Löschen sind
          gesperrt, Daueraufträge und Finanzierungen sind reine Planung. Beim Einschalten bucht
          FinanceFlow ab dem Tag, nichts rückwirkend.
        </p>
      )}
      {change.isError && (
        <div className="app-alert" role="alert">
          {errorMessage(change.error)}
        </div>
      )}
    </Card>
  );
}
