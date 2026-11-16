import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useMemo, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call } from "../../api/errors";
import { KEYS, invalidateAfterBookingChange, useAccounts, useCategories } from "../../api/queries";
import type { Account, Booking, BookingInput, BookingPage, CategoryTrees } from "../../api/types";
import { Button, ErrorState, LoadingState } from "../../components";
import { daysBefore, todayIso } from "../../lib/format";
import { readLocal, writeLocal } from "../../lib/storage";
import { newUuid } from "../../lib/uuid";
import { BookingFields } from "./BookingFields";
import {
  type BookingForm,
  type FormErrors,
  categoryIndex,
  emptyForm,
  serverFieldErrors,
  topCategories,
  validateForm,
} from "./model";

const LAST_ACCOUNT = "ff.capture.lastAccountId";
const CHIP_COUNT = 5;
const RECENT_DAYS = 90;

const SAVE_LABEL = { expense: "Ausgabe", income: "Einnahme", transfer: "Umbuchung" } as const;

/** Loads accounts and categories, then shows the form. */
export function CaptureForm({ onSaved }: { onSaved: (booking: Booking) => void }) {
  const accounts = useAccounts();
  const categories = useCategories();
  if (accounts.isError || categories.isError) {
    return (
      <ErrorState title="Konten oder Kategorien nicht geladen">
        Ohne sie lässt sich nichts erfassen. Bitte später nochmal versuchen.
      </ErrorState>
    );
  }
  if (!accounts.data || !categories.data) return <LoadingState />;
  return <CaptureFormLoaded accounts={accounts.data} trees={categories.data} onSaved={onSaved} />;
}

/** Last used account if it's still open, else the first open account. */
function defaultAccountId(accounts: readonly Account[]): string {
  const open = accounts.filter((account) => !account.closedOn);
  const last = readLocal(LAST_ACCOUNT);
  if (last && open.some((account) => String(account.id) === last)) return last;
  return open[0] ? String(open[0].id) : "";
}

function CaptureFormLoaded({
  accounts,
  trees,
  onSaved,
}: {
  accounts: readonly Account[];
  trees: CategoryTrees;
  onSaved: (booking: Booking) => void;
}) {
  const client = useQueryClient();
  const [form, setForm] = useState<BookingForm>(() =>
    emptyForm(todayIso(), defaultAccountId(accounts)),
  );
  const [errors, setErrors] = useState<FormErrors>({});
  const [message, setMessage] = useState<string>();
  // One key per capture form (QA-12): retries after a timeout reuse it, so the server never books twice.
  const [captureKey, setCaptureKey] = useState(newUuid);

  const chips = useMostUsed(form.kind, trees);

  const save = useMutation({
    mutationFn: (input: BookingInput) =>
      call<Booking>(() =>
        api.POST("/bookings", {
          params: { header: { "Idempotency-Key": captureKey } },
          body: input,
        }),
      ),
    onSuccess: async (booking) => {
      writeLocal(LAST_ACCOUNT, String(booking.account.id));
      await invalidateAfterBookingChange(client);
      onSaved(booking);
    },
    onError: (error) => {
      if (!(error instanceof ApiError) || !error.problem) {
        setMessage(
          "Keine Verbindung. Einfach nochmal speichern, es entsteht keine doppelte Buchung.",
        );
      } else if (error.code === "CAPTURE_KEY_REUSED") {
        // The first attempt did arrive, but the form was changed since. Start a fresh capture key.
        setCaptureKey(newUuid());
        setMessage(
          "Diese Buchung wurde schon vorher gespeichert, mit dem alten Inhalt. Bitte in der Buchungsliste prüfen. Nochmal speichern legt eine zweite an.",
        );
      } else {
        setErrors(serverFieldErrors(error.fieldErrors()));
        setMessage(error.message);
      }
    },
  });

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return; // double tap
    const result = validateForm(form);
    if (result.errors) {
      setErrors(result.errors);
      setMessage("Nicht gespeichert. Bitte die markierten Felder prüfen.");
      return;
    }
    setErrors({});
    setMessage(undefined);
    save.mutate(result.input);
  }

  const kind = form.kind === "correction" ? "expense" : form.kind;
  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <BookingFields
        variant="capture"
        form={form}
        onChange={(next) => {
          setForm(next);
          setErrors({});
        }}
        errors={errors}
        accounts={accounts}
        trees={trees}
        chips={chips}
      />
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <Button type="submit" variant="primary" large block disabled={save.isPending}>
        {save.isPending ? "Speichert …" : `${SAVE_LABEL[kind]} speichern`}
      </Button>
      <p className="ff-capture__hint app-hint">
        {form.kind === "transfer"
          ? "Eine Umbuchung ändert keine Einnahmen und Ausgaben, nur die Salden der beiden Konten."
          : "Betrag, Kategorie und Konto sind Pflicht. Das Datum ist heute, wenn nichts anderes gewählt ist."}
      </p>
    </form>
  );
}

/** Most-used categories of the last 90 days for the kind (WP-18); empty for transfers or while loading. */
function useMostUsed(kind: BookingForm["kind"], trees: CategoryTrees) {
  const categoryKind = kind === "income" || kind === "expense" ? kind : undefined;
  const today = todayIso();
  const recent = useQuery({
    queryKey: [...KEYS.bookings, "recent", categoryKind, today],
    enabled: categoryKind !== undefined,
    staleTime: 5 * 60_000,
    queryFn: () =>
      call<BookingPage>(() =>
        api.GET("/bookings", {
          params: {
            query: {
              kind: categoryKind,
              from: daysBefore(today, RECENT_DAYS),
              to: today,
              limit: 500,
            },
          },
        }),
      ),
  });
  const index = useMemo(() => categoryIndex(trees), [trees]);
  if (!categoryKind || !recent.data) return [];
  return topCategories(recent.data.items, index, CHIP_COUNT);
}
