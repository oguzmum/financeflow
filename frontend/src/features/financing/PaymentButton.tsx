import { useState } from "react";
import type { FinancingPaymentKind, OccurrenceStatus } from "../../api/types";
import { useCaptureEnabled } from "../../app/systemInfo";
import { Button } from "../../components";
import { formatDate } from "../../lib/format";
import { occurrenceAction } from "../standing-orders/model";
import { usePaymentAction } from "./api";

type Props = {
  financingId: number;
  /** Shown in messages and labels; for an extra payment incl. "· Sondertilgung". */
  name: string;
  dueDate: string;
  kind: FinancingPaymentKind;
  status: OccurrenceStatus;
  onDone: (message: string) => void;
  onError: (message: string) => void;
  /** `row`: a small ghost button in a table; `block`: full-width buttons with the explanation (phone sheet). */
  look?: "row" | "block";
};

/**
 * Aussetzen / Rückgängig for one financing payment (ADR-0010 §3). Like the standing-order occurrence button: skipping
 * a booked payment deletes its booking and needs a second click; nothing before `bookFrom`.
 */
export function PaymentButton({
  financingId,
  name,
  dueDate,
  kind,
  status,
  onDone,
  onError,
  look = "row",
}: Props) {
  const capture = useCaptureEnabled();
  const [confirm, setConfirm] = useState(false);
  const mutation = usePaymentAction({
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

  const run = () => mutation.mutate({ financingId, dueDate, kind, action, name });
  const block = look === "block";
  const label = `${name}, ${formatDate(dueDate)}`;
  const common = {
    block,
    className: block ? undefined : "app-so-action",
    disabled: mutation.isPending,
  };

  if (action === "undo") {
    return (
      <Button
        {...common}
        variant={block ? "secondary" : "ghost"}
        aria-label={block ? undefined : `${label}: Aussetzen rückgängig machen`}
        onClick={run}
      >
        Rückgängig
      </Button>
    );
  }
  if (confirm) {
    return (
      <>
        {block && (
          <p className="text-small app-hint">
            Die Buchung vom {formatDate(dueDate)} wird gelöscht und nicht neu angelegt.
          </p>
        )}
        <Button
          {...common}
          variant="danger"
          aria-label={block ? undefined : `${label}: aussetzen, die Buchung wird gelöscht`}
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
      {...common}
      variant={block ? "secondary" : "ghost"}
      aria-label={block ? undefined : `${label} aussetzen`}
      onClick={() => (status === "booked" ? setConfirm(true) : run())}
    >
      {block ? "Diese Zahlung aussetzen" : "Aussetzen"}
    </Button>
  );
}
