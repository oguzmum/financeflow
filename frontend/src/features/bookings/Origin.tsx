import { Link } from "react-router";
import type { BookingOrigin } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { Icon } from "../../components";
import { formatDate } from "../../lib/format";

/**
 * "Dauerauftrag" or "Finanzierung" badge of a booking a standing order (WP-40) or a financing (WP-42) produced;
 * nothing for other bookings. `linked`: the financing badge is a link (not inside another control, e.g. a row button).
 */
export function OriginTag({ origin, linked }: { origin?: BookingOrigin; linked?: boolean }) {
  if (!origin) return null;
  if (origin.financingId !== undefined && !linked) {
    return (
      <span className="ff-tag app-origin-tag" title={`Aus Finanzierung „${origin.financingName}“`}>
        <Icon name="financing" />
        Finanzierung
      </span>
    );
  }
  if (origin.financingId !== undefined) {
    return (
      <Link
        to={`${ROUTES.financings}/${origin.financingId}`}
        className="ff-tag app-origin-tag"
        title={`Aus Finanzierung „${origin.financingName}“`}
      >
        <Icon name="financing" />
        Finanzierung
      </Link>
    );
  }
  return (
    <span
      className="ff-tag app-origin-tag"
      title={`Aus Dauerauftrag „${origin.standingOrderName}“`}
    >
      <Icon name="standingOrders" />
      Dauerauftrag
    </span>
  );
}

/** Origin box in the edit panel: which order or financing produced the booking, with a link to it. */
export function OriginBox({ origin }: { origin: BookingOrigin }) {
  if (origin.financingId !== undefined) {
    return (
      <div className="app-origin">
        <span className="text-small ff-muted">Erzeugt von der Finanzierung</span>
        <Link className="text-body-strong" to={`${ROUTES.financings}/${origin.financingId}`}>
          {origin.financingName} › {origin.paymentKind === "extra" ? "Sondertilgung" : "Rate"}{" "}
          {formatDate(origin.dueDate)}
        </Link>
        <span className="text-small ff-muted">
          Änderungen hier gelten nur für diese Buchung. Löschen gilt als „ausgesetzt“, sie wird
          nicht neu angelegt.
        </span>
      </div>
    );
  }
  return (
    <div className="app-origin">
      <span className="text-small ff-muted">Erzeugt vom Dauerauftrag</span>
      <Link className="text-body-strong" to={`${ROUTES.standingOrders}/${origin.standingOrderId}`}>
        {origin.standingOrderName} › Ausführung {formatDate(origin.dueDate)}
      </Link>
      <span className="text-small ff-muted">
        Änderungen hier gelten nur für diese Buchung. Löschen gilt als „ausgesetzt“, sie wird nicht
        neu angelegt.
      </span>
    </div>
  );
}
