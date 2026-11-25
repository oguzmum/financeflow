import { useMutation, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call, errorMessage } from "../../api/errors";
import { invalidateAfterBookingChange } from "../../api/queries";
import type { Account, Booking, BookingInput, BookingOrigin, CategoryTrees } from "../../api/types";
import { Button } from "../../components";
import { BookingFields } from "./BookingFields";
import { OriginBox } from "./Origin";
import { type FormErrors, formFromBooking, serverFieldErrors, validateForm } from "./model";

type Props = {
  booking: Booking;
  /** The standing order that produced it, if any (WP-40). */
  origin?: BookingOrigin;
  accounts: readonly Account[];
  trees: CategoryTrees;
  onDone: () => void;
};

/** Edit and delete one booking (FR-TX-3). Mount it with `key={booking.id}` so the form resets per booking. */
export function EditBooking({ booking, origin, accounts, trees, onDone }: Props) {
  const client = useQueryClient();
  const [form, setForm] = useState(() => formFromBooking(booking));
  const [errors, setErrors] = useState<FormErrors>({});
  const [message, setMessage] = useState<string>();
  const [confirmDelete, setConfirmDelete] = useState(false);

  const keep = {
    accountId: String(booking.account.id),
    toAccountId: booking.toAccount ? String(booking.toAccount.id) : undefined,
    categoryId: booking.category ? String(booking.category.id) : undefined,
  };

  const fail = (error: unknown) => {
    if (error instanceof ApiError) setErrors(serverFieldErrors(error.fieldErrors()));
    setMessage(errorMessage(error));
  };
  const done = async () => {
    await invalidateAfterBookingChange(client);
    onDone();
  };

  const update = useMutation({
    mutationFn: (input: BookingInput) =>
      call<Booking>(() =>
        api.PUT("/bookings/{bookingId}", {
          params: { path: { bookingId: booking.id } },
          body: input,
        }),
      ),
    onSuccess: done,
    onError: fail,
  });
  const remove = useMutation({
    mutationFn: () =>
      call<unknown>(() =>
        api.DELETE("/bookings/{bookingId}", { params: { path: { bookingId: booking.id } } }),
      ),
    onSuccess: done,
    onError: fail,
  });
  const busy = update.isPending || remove.isPending;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (busy) return;
    const result = validateForm(form);
    if (result.errors) {
      setErrors(result.errors);
      setMessage("Nicht gespeichert. Bitte die markierten Felder prüfen.");
      return;
    }
    setErrors({});
    setMessage(undefined);
    update.mutate(result.input);
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      {origin && <OriginBox origin={origin} />}
      <BookingFields
        variant="edit"
        form={form}
        onChange={(next) => {
          setForm(next);
          setErrors({});
          setConfirmDelete(false);
        }}
        errors={errors}
        accounts={accounts}
        trees={trees}
        keep={keep}
      />
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions">
        <Button
          variant="danger"
          disabled={busy}
          onClick={() => (confirmDelete ? remove.mutate() : setConfirmDelete(true))}
        >
          {confirmDelete ? "Wirklich löschen?" : "Löschen"}
        </Button>
        <div className="app-form__actions-end">
          <Button disabled={busy} onClick={onDone}>
            Abbrechen
          </Button>
          <Button type="submit" variant="primary" disabled={busy}>
            {update.isPending ? "Speichert …" : "Speichern"}
          </Button>
        </div>
      </div>
      <p className="text-small ff-muted app-hint">
        {booking.kind === "correction"
          ? "Saldokorrekturen entstehen nur unter Konten; hier lassen sie sich ändern oder löschen."
          : "Saldokorrekturen entstehen nur unter Konten."}
      </p>
    </form>
  );
}
