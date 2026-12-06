import { useMutation, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, useState } from "react";
import { api } from "../../api/client";
import { ApiError, call } from "../../api/errors";
import { invalidateAfterBookingChange, useAccounts, useCategories } from "../../api/queries";
import type {
  Account,
  CategoryTrees,
  StandingOrder,
  StandingOrderCreate,
  StandingOrderInterval,
} from "../../api/types";
import {
  AmountInput,
  Button,
  ErrorState,
  Field,
  Input,
  LoadingState,
  Segmented,
  Select,
} from "../../components";
import { todayIso } from "../../lib/format";
import { newUuid } from "../../lib/uuid";
import { accountOptions, categoryOptions } from "../bookings/model";
import {
  INTERVALS,
  INTERVAL_LABEL,
  KIND_OPTIONS,
  NAME_MAX,
  NOTE_MAX,
  type OrderErrors,
  type OrderForm,
  changeOrderKind,
  emptyOrderForm,
  pastAnchorHint,
  serverOrderErrors,
  validateOrderForm,
} from "./model";
import { useCaptureEnabled } from "../../app/systemInfo";

type Props = {
  /** Preselected account (the one the page shows). */
  accountId?: number;
  onDone: (created?: StandingOrder) => void;
};

/** "Dauerauftrag anlegen": loads accounts and categories, then shows the form. */
export function CreateOrderForm({ accountId, onDone }: Props) {
  const accounts = useAccounts();
  const categories = useCategories();
  if (accounts.isError || categories.isError) {
    return (
      <ErrorState title="Konten oder Kategorien nicht geladen">
        Ohne sie lässt sich kein Dauerauftrag anlegen. Bitte später nochmal versuchen.
      </ErrorState>
    );
  }
  if (!accounts.data || !categories.data) return <LoadingState />;
  return (
    <CreateOrderFormLoaded
      accounts={accounts.data}
      trees={categories.data}
      accountId={accountId}
      onDone={onDone}
    />
  );
}

function CreateOrderFormLoaded({
  accounts,
  trees,
  accountId,
  onDone,
}: Props & { accounts: readonly Account[]; trees: CategoryTrees }) {
  const capture = useCaptureEnabled();
  const client = useQueryClient();
  const today = todayIso();
  const [form, setForm] = useState<OrderForm>(() => {
    const open = accounts.filter((account) => !account.closedOn);
    const preset = open.find((account) => account.id === accountId) ?? open[0];
    return emptyOrderForm(today, preset ? String(preset.id) : "");
  });
  const [errors, setErrors] = useState<OrderErrors>({});
  const [message, setMessage] = useState<string>();
  // One key per opened form (QA-12, as in capture): a retry after a timeout never creates a second order
  const [key, setKey] = useState(newUuid);

  const save = useMutation({
    mutationFn: (input: StandingOrderCreate) =>
      call<StandingOrder>(() =>
        api.POST("/standing-orders", {
          params: { header: { "Idempotency-Key": key } },
          body: input,
        }),
      ),
    onSuccess: async (order) => {
      // A due date of today is booked right away, so bookings and balances may have changed too
      await invalidateAfterBookingChange(client);
      onDone(order);
    },
    onError: (error) => {
      if (!(error instanceof ApiError) || !error.problem) {
        setMessage(
          "Keine Verbindung. Einfach nochmal anlegen, es entsteht kein doppelter Auftrag.",
        );
      } else if (error.code === "CAPTURE_KEY_REUSED") {
        setKey(newUuid());
        setMessage(
          "Dieser Dauerauftrag wurde schon vorher angelegt, mit dem alten Inhalt. Bitte in der Liste prüfen. Nochmal anlegen legt einen zweiten an.",
        );
      } else {
        const fields = serverOrderErrors(error.code, error.message, error.fieldErrors(), form.kind);
        setErrors(fields);
        setMessage(Object.keys(fields).length > 0 ? "Nicht angelegt." : error.message);
      }
    },
  });

  const set = (patch: Partial<OrderForm>) => {
    setForm((current) => ({ ...current, ...patch }));
    setErrors({});
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return;
    const result = validateOrderForm(form);
    if (result.errors) {
      setErrors(result.errors);
      setMessage("Nicht angelegt. Bitte die markierten Felder prüfen.");
      return;
    }
    setErrors({});
    setMessage(undefined);
    save.mutate(result.input);
  }

  const transfer = form.kind === "transfer";
  // While capture is off nothing is booked at all (WP-53); the page says so
  const hint = capture ? pastAnchorHint(form, today) : undefined;
  const accountChoices = accountOptions(accounts);

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <Segmented
        label="Art"
        options={KIND_OPTIONS}
        value={form.kind}
        colorByKind
        onChange={(kind) => {
          setForm((current) => changeOrderKind(current, kind));
          setErrors({});
        }}
      />
      <Field label="Bezeichnung" error={errors.name}>
        {(control) => (
          <Input
            {...control}
            required
            maxLength={NAME_MAX}
            autoComplete="off"
            placeholder="z. B. Miete"
            value={form.name}
            onChange={(event) => set({ name: event.target.value })}
          />
        )}
      </Field>
      <div className="ff-capture__row">
        <Field label={transfer ? "Von Konto" : "Konto"} error={errors.accountId}>
          {(control) => (
            <Select
              {...control}
              value={form.accountId}
              onChange={(event) => set({ accountId: event.target.value })}
            >
              {form.accountId === "" && <option value="">Konto wählen</option>}
              {accountChoices.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </Select>
          )}
        </Field>
        {transfer ? (
          <Field label="Nach Konto" error={errors.toAccountId}>
            {(control) => (
              <Select
                {...control}
                value={form.toAccountId}
                onChange={(event) => set({ toAccountId: event.target.value })}
              >
                <option value="">Konto wählen</option>
                {accountChoices.map((option) => (
                  <option key={option.value} value={option.value}>
                    {option.label}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        ) : (
          <Field label="Kategorie" error={errors.categoryId}>
            {(control) => (
              <Select
                {...control}
                value={form.categoryId}
                onChange={(event) => set({ categoryId: event.target.value })}
              >
                <option value="">Kategorie wählen</option>
                {categoryOptions(trees, form.kind).map((group) => (
                  <optgroup key={group.label} label={group.label}>
                    {group.options.map((option) => (
                      <option key={option.value} value={option.value}>
                        {option.label}
                      </option>
                    ))}
                  </optgroup>
                ))}
              </Select>
            )}
          </Field>
        )}
        <Field label="Intervall" error={errors.interval}>
          {(control) => (
            <Select
              {...control}
              value={form.interval}
              onChange={(event) => set({ interval: event.target.value as StandingOrderInterval })}
            >
              {INTERVALS.map((interval) => (
                <option key={interval} value={interval}>
                  {INTERVAL_LABEL[interval]}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field label="Betrag" error={errors.amount}>
          {(control) => (
            <AmountInput
              {...control}
              placeholder="0,00"
              value={form.amount}
              onChange={(event) => set({ amount: event.target.value })}
            />
          )}
        </Field>
      </div>
      <Field
        label="Erste Ausführung"
        error={errors.anchorDate}
        help="Legt den Tag fest (bei jährlich auch den Monat)."
      >
        {(control) => (
          <Input
            {...control}
            type="date"
            required
            value={form.anchorDate}
            onChange={(event) => set({ anchorDate: event.target.value })}
          />
        )}
      </Field>
      {hint && (
        <p className="text-small app-so-info" role="note">
          {hint}
        </p>
      )}
      <div className="ff-capture__row">
        <Field label="Letzte Ausführung" error={errors.endDate} help="Leer: unbefristet">
          {(control) => (
            <Input
              {...control}
              type="date"
              value={form.endDate}
              onChange={(event) => set({ endDate: event.target.value })}
            />
          )}
        </Field>
        <Field label="Notiz" error={errors.note}>
          {(control) => (
            <Input
              {...control}
              placeholder="optional"
              maxLength={NOTE_MAX}
              value={form.note}
              onChange={(event) => set({ note: event.target.value })}
            />
          )}
        </Field>
      </div>
      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions app-form__actions--end">
        <div className="app-form__actions-end">
          <Button disabled={save.isPending} onClick={() => onDone()}>
            Abbrechen
          </Button>
          <Button type="submit" variant="primary" disabled={save.isPending}>
            {save.isPending ? "Legt an …" : "Anlegen"}
          </Button>
        </div>
      </div>
    </form>
  );
}
