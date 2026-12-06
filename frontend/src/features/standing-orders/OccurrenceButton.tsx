import { useState } from "react";
import type { OccurrenceStatus } from "../../api/types";
import { useCaptureEnabled } from "../../app/systemInfo";
import { Button } from "../../components";
import { formatDate } from "../../lib/format";
import { useOccurrenceAction } from "./api";
import { occurrenceAction } from "./model";

type Props = {
  orderId: number;
  name: string;
  dueDate: string;
  status: OccurrenceStatus;
  onDone: (message: string) => void;
  onError: (message: string) => void;
  /** `row`: a small ghost button in a table; `block`: full-width buttons with the explanation (phone sheet). */
  look?: "row" | "block";
  /** Block look only: the label of the skip button ("Diesen Monat aussetzen"). */
  skipLabel?: string;
};

/**
 * Aussetzen / Rückgängig for one occurrence (ADR-0009 §3). Skipping a booked occurrence deletes its booking, so it
 * needs a second click that says so. Nothing is offered before the order's `bookFrom` (`not_booked`).
 */
export function OccurrenceButton({
  orderId,
  name,
  dueDate,
  status,
  onDone,
  onError,
  look = "row",
  skipLabel = "Aussetzen",
}: Props) {
  const capture = useCaptureEnabled();
  const [confirm, setConfirm] = useState(false);
  const mutation = useOccurrenceAction({
    onDone: (message) => {
      setConfirm(false);
      onDone(message);
    },
    onError: (message) => {
      setConfirm(false);
      onError(message);
    },
  });
  const action = occurrenceAction(status);
  // Planning data only while capture is off (WP-53 Q19): no skip, no undo
  if (!action || !capture) return null;

  const run = () => mutation.mutate({ orderId, dueDate, action, name });
  const block = look === "block";
  const what = `${name}, ${formatDate(dueDate)}`;

  if (action === "undo") {
    return (
      <Button
        variant={block ? "secondary" : "ghost"}
        block={block}
        className={block ? undefined : "app-so-action"}
        disabled={mutation.isPending}
        aria-label={block ? undefined : `${what}: Aussetzen rückgängig machen`}
        onClick={run}
      >
        Rückgängig
      </Button>
    );
  }

  const needsConfirm = status === "booked";
  if (confirm) {
    return (
      <>
        {block && (
          <p className="text-small app-hint">
            Die Buchung vom {formatDate(dueDate)} wird gelöscht und nicht neu angelegt.
          </p>
        )}
        <Button
          variant="danger"
          block={block}
          className={block ? undefined : "app-so-action"}
          disabled={mutation.isPending}
          aria-label={block ? undefined : `${what}: aussetzen, die Buchung wird gelöscht`}
          title="Die Buchung wird gelöscht"
          onClick={run}
        >
          {block ? "Aussetzen und Buchung löschen" : "Buchung löschen?"}
        </Button>
      </>
    );
  }
  return (
    <Button
      variant={block ? "secondary" : "ghost"}
      block={block}
      className={block ? undefined : "app-so-action"}
      disabled={mutation.isPending}
      aria-label={block ? undefined : `${what} aussetzen`}
      onClick={() => (needsConfirm ? setConfirm(true) : run())}
    >
      {block ? skipLabel : "Aussetzen"}
    </Button>
  );
}
