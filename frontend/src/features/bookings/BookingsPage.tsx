import { useInfiniteQuery } from "@tanstack/react-query";
import { type ReactNode, useState } from "react";
import { api } from "../../api/client";
import { call, errorMessage } from "../../api/errors";
import { KEYS, useAccounts, useCategories } from "../../api/queries";
import type { Account, Booking, BookingOrigin, BookingPage, CategoryTrees } from "../../api/types";
import { useCapture } from "../../app/capture";
import { ROUTES } from "../../app/navigation";
import { useCaptureEnabled } from "../../app/systemInfo";
import {
  Amount,
  Button,
  ButtonLink,
  CategoryChip,
  EmptyState,
  ErrorState,
  Field,
  Input,
  KindBadge,
  LoadingState,
  PageHeader,
  Select,
  Sheet,
} from "../../components";
import { formatDayHeading, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { existingChoice } from "../categories/restructuring";
import { useOrigins } from "../standing-orders/api";
import { OriginTag } from "./Origin";
import { EditBooking } from "./EditBooking";
import {
  PERIODS,
  type PeriodKey,
  accountOptions,
  displayValue,
  groupByDay,
  periodRange,
  rowAccounts,
  rowTitle,
} from "./model";

const PAGE_SIZE = 100;

type Filters = { q: string; period: PeriodKey; accountId: string; categoryId: string };
const NO_FILTERS: Filters = { q: "", period: "all", accountId: "", categoryId: "" };

/**
 * Booking list (WP-18, FR-TX-4): search and filters, day groups, cursor paging, edit and delete. While capture is off
 * (WP-53) the list is read-only: Money Manager is the source, a change here would be replaced by the next import.
 */
export function BookingsPage() {
  const capture = useCaptureEnabled();
  const accounts = useAccounts();
  const categories = useCategories();
  const [filters, setFilters] = useState<Filters>(NO_FILTERS);
  const [selected, setSelected] = useState<Booking>();
  const wide = useMediaQuery("(min-width: 1200px)");

  // One request per typing pause, not per keystroke
  const q = useDebounced(filters.q.trim());
  const range = periodRange(filters.period, todayIso());
  // A category merged away or deleted meanwhile (WP-45) no longer filters
  const categoryId = existingChoice(categories.data, filters.categoryId, "");
  const query = {
    q: q || undefined,
    from: range.from,
    to: range.to,
    accountId: filters.accountId ? Number(filters.accountId) : undefined,
    categoryId: categoryId ? Number(categoryId) : undefined,
  };

  const list = useInfiniteQuery({
    queryKey: [...KEYS.bookings, "list", query],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      call<BookingPage>(() =>
        api.GET("/bookings", {
          params: { query: { ...query, limit: PAGE_SIZE, cursor: pageParam } },
        }),
      ),
    getNextPageParam: (last) => last.nextCursor,
  });

  const bookings = list.data?.pages.flatMap((page) => page.items) ?? [];
  // Which bookings a standing order produced (badge); the ledger itself doesn't know
  const origins = useOrigins(bookings.map((booking) => booking.id)).data;
  const filtered = JSON.stringify(filters) !== JSON.stringify(NO_FILTERS);
  const set = (patch: Partial<Filters>) => setFilters((current) => ({ ...current, ...patch }));

  const select = capture ? setSelected : undefined;
  const editor = capture && selected && accounts.data && categories.data && (
    <EditBooking
      key={selected.id}
      booking={selected}
      origin={origins?.get(selected.id)}
      accounts={accounts.data}
      trees={categories.data}
      onDone={() => setSelected(undefined)}
    />
  );

  return (
    <>
      <PageHeader title="Buchungen" context="Neueste zuerst" />
      <FilterBar
        filters={filters}
        onChange={set}
        onReset={() => setFilters(NO_FILTERS)}
        accounts={accounts.data ?? []}
        trees={categories.data}
      />

      <div className="app-split">
        <div className="app-split__main">
          {list.isPending ? (
            <LoadingState />
          ) : list.isError ? (
            <ErrorState title="Buchungen nicht geladen">{errorMessage(list.error)}</ErrorState>
          ) : bookings.length === 0 ? (
            <NoBookings filtered={filtered} onReset={() => setFilters(NO_FILTERS)} />
          ) : (
            <>
              <p className="text-small ff-muted app-count">
                {bookings.length} {bookings.length === 1 ? "Buchung" : "Buchungen"}
                {list.hasNextPage ? " geladen, weitere vorhanden" : ""}
              </p>
              <BookingTable
                bookings={bookings}
                origins={origins}
                selectedId={selected?.id}
                onSelect={select}
              />
              <BookingRows bookings={bookings} origins={origins} onSelect={select} />
              <div className="app-more-button">
                <Button
                  disabled={!list.hasNextPage || list.isFetchingNextPage}
                  onClick={() => list.fetchNextPage()}
                >
                  {list.isFetchingNextPage
                    ? "Lädt …"
                    : list.hasNextPage
                      ? "Weitere laden"
                      : "Keine weiteren Buchungen"}
                </Button>
              </div>
            </>
          )}
        </div>

        {wide && editor && (
          <aside className="ff-card app-split__panel" aria-label="Buchung bearbeiten">
            <h2 className="ff-card__title">Buchung bearbeiten</h2>
            {editor}
          </aside>
        )}
      </div>

      {!wide && (
        <Sheet
          open={Boolean(editor)}
          onClose={() => setSelected(undefined)}
          title="Buchung bearbeiten"
        >
          {editor}
        </Sheet>
      )}
    </>
  );
}

function FilterBar({
  filters,
  onChange,
  onReset,
  accounts,
  trees,
}: {
  filters: Filters;
  onChange: (patch: Partial<Filters>) => void;
  onReset: () => void;
  accounts: readonly Account[];
  trees?: CategoryTrees;
}) {
  return (
    <div className="app-filters" role="search">
      <Field label="Suche" className="app-filters__search">
        {(control) => (
          <Input
            {...control}
            type="search"
            maxLength={200}
            placeholder="Notiz, Beschreibung, Kategorie"
            value={filters.q}
            onChange={(event) => onChange({ q: event.target.value })}
          />
        )}
      </Field>
      <Field label="Zeitraum">
        {(control) => (
          <Select
            {...control}
            value={filters.period}
            onChange={(event) => onChange({ period: event.target.value as PeriodKey })}
          >
            {PERIODS.map((period) => (
              <option key={period.value} value={period.value}>
                {period.label}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <Field label="Konto">
        {(control) => (
          <Select
            {...control}
            value={filters.accountId}
            onChange={(event) => onChange({ accountId: event.target.value })}
          >
            <option value="">Alle Konten</option>
            {accountOptions(accounts, { includeClosed: true }).map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <Field label="Kategorie">
        {(control) => (
          <Select
            {...control}
            value={filters.categoryId}
            onChange={(event) => onChange({ categoryId: event.target.value })}
          >
            <option value="">Alle Kategorien</option>
            {trees &&
              (
                [
                  ["Ausgaben", trees.expense],
                  ["Einnahmen", trees.income],
                ] as const
              ).map(([label, tree]) => (
                <optgroup key={label} label={label}>
                  {tree.flatMap((main) => [
                    <option key={main.id} value={main.id}>
                      {main.name}
                    </option>,
                    ...main.subcategories.map((sub) => (
                      <option key={sub.id} value={sub.id}>
                        {`${main.name} › ${sub.name}`}
                      </option>
                    )),
                  ])}
                </optgroup>
              ))}
          </Select>
        )}
      </Field>
      <Button variant="ghost" className="app-filters__reset" onClick={onReset}>
        Zurücksetzen
      </Button>
    </div>
  );
}

function NoBookings({ filtered, onReset }: { filtered: boolean; onReset: () => void }) {
  const { openCapture } = useCapture();
  const capture = useCaptureEnabled();
  return filtered ? (
    <EmptyState
      title="Keine Buchungen passen zu den Filtern."
      action={<Button onClick={onReset}>Filter zurücksetzen</Button>}
    />
  ) : !capture ? (
    <EmptyState
      title="Noch keine Buchungen."
      action={
        <ButtonLink to={ROUTES.import} variant="primary">
          Zum Import
        </ButtonLink>
      }
    >
      Die Buchungen kommen aus Money Manager: erst die ganze Historie, dann Monat für Monat.
    </EmptyState>
  ) : (
    <EmptyState
      title="Noch keine Buchungen."
      action={
        <Button variant="primary" onClick={openCapture}>
          Buchung erfassen
        </Button>
      }
    >
      Erfasse die erste Buchung oder übernimm die Historie über den Import.
    </EmptyState>
  );
}

function CategoryCell({ booking }: { booking: Booking }) {
  if (!booking.category) return <span className="ff-muted">—</span>;
  return <CategoryChip main={booking.category.main} sub={booking.category.subcategory} />;
}

/** Desktop: the WP-18 table with day group rows. Hidden on phones (CSS). */
type Origins = ReadonlyMap<number, BookingOrigin> | undefined;

function BookingTable({
  bookings,
  origins,
  selectedId,
  onSelect,
}: {
  bookings: readonly Booking[];
  origins: Origins;
  selectedId?: number;
  /** Absent: read-only rows (capture off, WP-53). */
  onSelect?: (booking: Booking) => void;
}) {
  return (
    <div className="ff-table-wrap app-only-wide">
      <table className="ff-table">
        <thead>
          <tr>
            <th>Art</th>
            <th>Kategorie</th>
            <th>Konto</th>
            <th>Notiz</th>
            <th className="num">Betrag</th>
          </tr>
        </thead>
        <tbody>
          {groupByDay(bookings).map((group) => [
            <tr key={group.date} className="ff-day">
              <td colSpan={5}>{formatDayHeading(group.date)}</td>
            </tr>,
            ...group.items.map((booking) => (
              <tr
                key={booking.id}
                className={
                  onSelect
                    ? `app-click-row${booking.id === selectedId ? " is-selected" : ""}`
                    : undefined
                }
                onClick={onSelect && (() => onSelect(booking))}
              >
                <td>
                  {onSelect ? (
                    <button
                      type="button"
                      className="app-row-button"
                      aria-label={`${rowTitle(booking)} vom ${formatDayHeading(booking.date)} bearbeiten`}
                      onClick={(event) => {
                        event.stopPropagation();
                        onSelect(booking);
                      }}
                    >
                      <KindBadge kind={booking.kind} />
                    </button>
                  ) : (
                    <KindBadge kind={booking.kind} />
                  )}
                </td>
                <td>
                  <CategoryCell booking={booking} />
                </td>
                <td>{rowAccounts(booking)}</td>
                <td className="ff-note">
                  <OriginTag origin={origins?.get(booking.id)} linked />
                  {booking.note}
                </td>
                <td className="num">
                  <Amount value={cents(displayValue(booking))} kind={booking.kind} />
                </td>
              </tr>
            )),
          ])}
        </tbody>
      </table>
    </div>
  );
}

/** Phones: the same data as stacked rows (design system `ff-rows`); a tap opens the edit sheet. */
function BookingRows({
  bookings,
  origins,
  onSelect,
}: {
  bookings: readonly Booking[];
  origins: Origins;
  onSelect?: (booking: Booking) => void;
}) {
  return (
    <ul className="ff-rows app-only-narrow app-rows">
      {groupByDay(bookings).map((group) => [
        <li key={group.date} className="ff-rows__day">
          <span>{formatDayHeading(group.date)}</span>
        </li>,
        ...group.items.map((booking) => (
          <li key={booking.id}>
            <RowTap onClick={onSelect && (() => onSelect(booking))}>
              <span className="ff-row__main">{rowTitle(booking)}</span>
              <Amount value={cents(displayValue(booking))} kind={booking.kind} />
              <span className="ff-row__meta">
                <OriginTag origin={origins?.get(booking.id)} />
                {[rowAccounts(booking), booking.note].filter(Boolean).join(" · ")}
              </span>
            </RowTap>
          </li>
        )),
      ])}
    </ul>
  );
}

/** A phone row: a button that opens the editor, or plain text while capture is off (WP-53). */
export function RowTap({ onClick, children }: { onClick?: () => void; children: ReactNode }) {
  return onClick ? (
    <button type="button" className="ff-row app-row-tap" onClick={onClick}>
      {children}
    </button>
  ) : (
    <div className="ff-row">{children}</div>
  );
}
