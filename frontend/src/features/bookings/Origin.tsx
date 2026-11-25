import { Link } from "react-router";
import type { BookingOrigin } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { Icon } from "../../components";
import { formatDate } from "../../lib/format";

/** "Dauerauftrag" badge of a booking a standing order produced (WP-40); nothing for other bookings. */
export function OriginTag({ origin }: { origin?: BookingOrigin }) {
  if (!origin) return null;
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

/** Origin box in the edit panel: which order and occurrence produced the booking, with a link to the order. */
export function OriginBox({ origin }: { origin: BookingOrigin }) {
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
