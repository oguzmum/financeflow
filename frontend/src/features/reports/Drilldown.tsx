import { useState } from "react";
import { errorMessage } from "../../api/errors";
import { useAccounts, useCategories } from "../../api/queries";
import type { Booking, Scope } from "../../api/types";
import { Amount, Button, ErrorState, LoadingState, Sheet } from "../../components";
import { formatDate, formatDayHeading, monthName } from "../../lib/format";
import { cents } from "../../lib/money";
import { SCOPE_LABEL } from "../accounts/model";
import { EditBooking } from "../bookings/EditBooking";
import { groupByDay, rowTitle } from "../bookings/model";
import { COST_TYPE_LABEL, type CellRef, type ReportKind, REPORT_TITLE } from "./model";
import { useCellBookings } from "./useReports";

type Props = {
  kind: ReportKind;
  year: number;
  scope: Scope;
  /** The open cell; undefined closes the panel. */
  cell?: CellRef;
  onClose: () => void;
};

/**
 * Drill-down (FR-IE-4): the bookings behind one cell, with their sum. A side panel from 900px, a bottom sheet below.
 * Tapping a booking edits it in place; afterwards the list and the matrix reload.
 */
export function Drilldown({ kind, year, scope, cell, onClose }: Props) {
  return (
    <Sheet
      open={cell !== undefined}
      onClose={onClose}
      title={cell?.label ?? "Buchungen"}
      variant="side"
    >
      {cell && (
        <CellBookings
          key={JSON.stringify(cell)}
          kind={kind}
          year={year}
          scope={scope}
          cell={cell}
        />
      )}
    </Sheet>
  );
}

function contextLine(kind: ReportKind, year: number, scope: Scope, cell: CellRef): string {
  const whole = cell.month ? `${monthName(cell.month)} ${year}` : `Jahr ${year}`;
  const period = cell.until ? `${whole} bis ${formatDate(cell.until)}` : whole;
  const group = cell.group && !cell.costType ? COST_TYPE_LABEL[cell.group] : REPORT_TITLE[kind];
  return [period, SCOPE_LABEL[scope], group].join(" · ");
}

function CellBookings({
  kind,
  year,
  scope,
  cell,
}: {
  kind: ReportKind;
  year: number;
  scope: Scope;
  cell: CellRef;
}) {
  const bookings = useCellBookings(kind, year, scope, cell);
  const accounts = useAccounts();
  const categories = useCategories();
  const [editing, setEditing] = useState<Booking>();

  if (editing && accounts.data && categories.data) {
    return (
      <div className="app-drill__edit">
        <Button variant="ghost" className="app-drill__back" onClick={() => setEditing(undefined)}>
          ‹ Zurück zur Zelle
        </Button>
        <EditBooking
          key={editing.id}
          booking={editing}
          accounts={accounts.data}
          trees={categories.data}
          onDone={() => setEditing(undefined)}
        />
      </div>
    );
  }

  const context = (
    <p className="text-small ff-muted app-drill__context">{contextLine(kind, year, scope, cell)}</p>
  );
  if (bookings.isPending) {
    return (
      <>
        {context}
        <LoadingState />
      </>
    );
  }
  if (bookings.isError) {
    return (
      <>
        {context}
        <ErrorState title="Buchungen nicht geladen">{errorMessage(bookings.error)}</ErrorState>
      </>
    );
  }

  const items = bookings.data;
  const sum = cents(items.reduce((total, booking) => total + booking.amount, 0));
  // One category: the title says it; otherwise each row names its category
  const showCategory = cell.categoryId === undefined;

  return (
    <>
      {context}
      <div className="app-drill__sum">
        <span className="text-small ff-muted">
          {items.length} {items.length === 1 ? "Buchung" : "Buchungen"}
        </span>
        <span className="ff-balance">
          <Amount value={sum} kind={kind} />
        </span>
      </div>
      {items.length === 0 ? (
        <p className="ff-muted">Keine Buchungen in dieser Zelle.</p>
      ) : (
        <ul className="ff-rows app-rows app-drill__rows">
          {groupByDay(items).map((group) => [
            <li key={group.date} className="ff-rows__day">
              <span>{formatDayHeading(group.date)}</span>
            </li>,
            ...group.items.map((booking) => {
              const text = booking.note || booking.description;
              return (
                <li key={booking.id}>
                  <button
                    type="button"
                    className="ff-row app-row-tap"
                    onClick={() => setEditing(booking)}
                  >
                    <span className="ff-row__main">{text || rowTitle(booking)}</span>
                    <Amount value={cents(booking.amount)} kind={kind} />
                    <span className="ff-row__meta">
                      {[showCategory && text && rowTitle(booking), booking.account.name]
                        .filter(Boolean)
                        .join(" · ")}
                    </span>
                  </button>
                </li>
              );
            }),
          ])}
        </ul>
      )}
      <div className="app-drill__foot">
        <div className="app-figure">
          <span className="text-body-strong">Summe</span>
          <Amount value={sum} kind={kind} className="app-figure__value" />
        </div>
        <p className="text-small ff-muted app-card-text">
          Genau die Buchungen, die den Zellwert ergeben. Eine Buchung antippen öffnet sie zum
          Bearbeiten.
        </p>
      </div>
    </>
  );
}
