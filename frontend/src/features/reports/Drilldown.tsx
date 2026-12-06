import { useState } from "react";
import { Link } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts, useCategories } from "../../api/queries";
import type { Booking, Scope } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { Amount, Button, ButtonLink, ErrorState, LoadingState, Sheet } from "../../components";
import { formatDate, formatDayHeading, monthName } from "../../lib/format";
import { cents } from "../../lib/money";
import { SCOPE_LABEL } from "../accounts/model";
import { RowTap } from "../bookings/BookingsPage";
import { useCaptureEnabled } from "../../app/systemInfo";
import { EditBooking } from "../bookings/EditBooking";
import { groupByDay, rowTitle } from "../bookings/model";
import {
  COST_TYPE_LABEL,
  type CellRef,
  includesPlanned,
  PLANNED_LABEL,
  type ReportKind,
  type ReportPlanned,
  REPORT_TITLE,
} from "./model";
import { useCellBookings } from "./useReports";

type Props = {
  kind: ReportKind;
  year: number;
  scope: Scope;
  /** The open cell; undefined closes the panel. */
  cell?: CellRef;
  /** The planned wishlist line of the report (WP-48), if it has one. */
  planned?: ReportPlanned;
  onClose: () => void;
};

/**
 * Drill-down (FR-IE-4): the bookings behind one cell, with their sum. A side panel from 900px, a bottom sheet below.
 * Tapping a booking edits it in place; afterwards the list and the matrix reload.
 */
export function Drilldown({ kind, year, scope, cell, planned, onClose }: Props) {
  return (
    <Sheet
      open={cell !== undefined}
      onClose={onClose}
      title={cell?.label ?? "Buchungen"}
      variant="side"
    >
      {cell?.planned && planned ? (
        <PlannedWishes year={year} scope={scope} cell={cell} planned={planned} />
      ) : (
        cell && (
          <CellBookings
            key={JSON.stringify(cell)}
            kind={kind}
            year={year}
            scope={scope}
            cell={cell}
            planned={includesPlanned(planned, cell) ? planned : undefined}
          />
        )
      )}
    </Sheet>
  );
}

function contextLine(kind: ReportKind, year: number, scope: Scope, cell: CellRef): string {
  const whole = cell.period
    ? cell.year !== undefined
      ? `Jahr ${cell.year}`
      : cell.period.from === cell.period.to
        ? `Jahr ${cell.period.from}`
        : `${cell.period.from}–${cell.period.to}`
    : cell.month
      ? `${monthName(cell.month)} ${year}`
      : `Jahr ${year}`;
  const period = cell.until ? `${whole} bis ${formatDate(cell.until)}` : whole;
  const group = cell.group && !cell.costType ? COST_TYPE_LABEL[cell.group] : REPORT_TITLE[kind];
  return [period, SCOPE_LABEL[scope], group].join(" · ");
}

/** The planned wishlist cell (WP-48): the open wishes that make up the line, no bookings. */
function PlannedWishes({
  year,
  scope,
  cell,
  planned,
}: {
  year: number;
  scope: Scope;
  cell: CellRef;
  planned: ReportPlanned;
}) {
  const count = planned.items.length;
  return (
    <>
      <p className="text-small ff-muted app-drill__context">
        {contextLine("expense", year, scope, { ...cell, month: planned.month })}
      </p>
      <div className="app-drill__sum">
        <span className="text-small ff-muted">
          {count} {count === 1 ? "offener Wunsch" : "offene Wünsche"}
        </span>
        <span className="ff-balance">
          <Amount value={cents(planned.amount)} className="app-planned" />
        </span>
      </div>
      <ul className="ff-rows app-rows app-drill__rows">
        {planned.items.map((item) => (
          <li key={item.id}>
            <div className="ff-row">
              <span className="ff-row__main">{item.name}</span>
              <Amount value={cents(item.countedPrice)} className="app-planned" />
            </div>
          </li>
        ))}
      </ul>
      <div className="app-drill__foot">
        <div className="app-figure">
          <span className="text-body-strong">Summe</span>
          <Amount value={cents(planned.amount)} className="app-figure__value app-planned" />
        </div>
        <p className="text-small ff-muted app-card-text">
          Geplant, nicht gebucht: offene Wünsche mit ihrem eingerechneten Preis. Es entsteht keine
          Buchung.
        </p>
        <ButtonLink variant="ghost" className="app-card-link" to={ROUTES.wishlist}>
          Zur Wunschliste
        </ButtonLink>
      </div>
    </>
  );
}

function CellBookings({
  kind,
  year,
  scope,
  cell,
  planned,
}: {
  kind: ReportKind;
  year: number;
  scope: Scope;
  cell: CellRef;
  /** Set when the cell value includes the planned wishlist line: it is listed as one extra entry. */
  planned?: ReportPlanned;
}) {
  const bookings = useCellBookings(kind, year, scope, cell);
  const accounts = useAccounts();
  const categories = useCategories();
  const [editing, setEditing] = useState<Booking>();
  const capture = useCaptureEnabled(); // read-only while capture is off (WP-53)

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
  const plannedAmount = planned ? planned.amount : 0;
  const sum = cents(items.reduce((total, booking) => total + booking.amount, plannedAmount));
  // One category: the title says it; otherwise each row names its category
  const showCategory = cell.categoryId === undefined;

  return (
    <>
      {context}
      <div className="app-drill__sum">
        <span className="text-small ff-muted">
          {items.length} {items.length === 1 ? "Buchung" : "Buchungen"}
          {planned && " + Wunschliste (geplant)"}
        </span>
        <span className="ff-balance">
          <Amount value={sum} kind={kind} className={planned ? "app-planned" : undefined} />
        </span>
      </div>
      {planned && (
        <ul className="ff-rows app-rows app-drill__rows">
          <li>
            <Link to={ROUTES.wishlist} className="ff-row app-row-tap">
              <span className="ff-row__main app-planned">{PLANNED_LABEL}</span>
              <Amount value={cents(planned.amount)} kind={kind} className="app-planned" />
              <span className="ff-row__meta">
                {planned.items.length}{" "}
                {planned.items.length === 1 ? "offener Wunsch" : "offene Wünsche"} · keine Buchung
              </span>
            </Link>
          </li>
        </ul>
      )}
      {items.length === 0 && !planned ? (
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
                  <RowTap onClick={capture ? () => setEditing(booking) : undefined}>
                    <span className="ff-row__main">{text || rowTitle(booking)}</span>
                    <Amount value={cents(booking.amount)} kind={kind} />
                    <span className="ff-row__meta">
                      {[showCategory && text && rowTitle(booking), booking.account.name]
                        .filter(Boolean)
                        .join(" · ")}
                    </span>
                  </RowTap>
                </li>
              );
            }),
          ])}
        </ul>
      )}
      <div className="app-drill__foot">
        <div className="app-figure">
          <span className="text-body-strong">Summe</span>
          <Amount
            value={sum}
            kind={kind}
            className={planned ? "app-figure__value app-planned" : "app-figure__value"}
          />
        </div>
        <p className="text-small ff-muted app-card-text">
          Genau die Buchungen, die den Zellwert ergeben. Eine Buchung antippen öffnet sie zum
          Bearbeiten.
        </p>
      </div>
    </>
  );
}
