import { type FormEvent, useRef, useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import type { CategoryTrees } from "../../api/types";
import { AmountInput, Button, Field, Input, Segmented, Select } from "../../components";
import { formatAmount } from "../../lib/format";
import { cents, parseAmountInput } from "../../lib/money";
import { amountText } from "../bookings/model";
import {
  type SettingsErrors,
  type SettingsForm,
  type WishErrors,
  type WishForm,
  type WishItem,
  type WishlistSettings,
  DAYS_MAX,
  NAME_MAX,
  NOTE_MAX,
  PRIORITIES,
  PRIORITY_LABEL,
  REASON_MAX,
  closingDateError,
  emptyWishForm,
  expenseCategoryOptions,
  formFromItem,
  parseNonNegative,
  serverWishErrors,
  toInput,
  toSettings,
  validateSettings,
  validateWish,
} from "./model";
import { useSaveSettings, useWishAction } from "./useWishlist";

type Done = (message?: string) => void;

function Alert({ message }: { message?: string }) {
  if (!message) return null;
  return (
    <div className="app-alert" role="alert">
      {message}
    </div>
  );
}

// --- create / edit -------------------------------------------------------------------------------------------------

/**
 * Create or edit a wish. Creating offers "Speichern & nächstes" (the form stays open and empties, for carrying over
 * an old list in one go). A bought wish also edits its paid price and date.
 */
export function WishFormView({
  item,
  today,
  onDone,
}: {
  item?: WishItem;
  today: string;
  onDone: Done;
}) {
  const action = useWishAction();
  const bought = item?.status === "bought";
  const [form, setForm] = useState<WishForm>(() =>
    item ? formFromItem(item) : emptyWishForm(today),
  );
  const [errors, setErrors] = useState<WishErrors>({});
  const [message, setMessage] = useState<string>();
  const [saved, setSaved] = useState<string>();
  const nameRef = useRef<HTMLInputElement>(null);
  const next = useRef(false);

  const set = <K extends keyof WishForm>(key: K, value: WishForm[K]) => {
    setForm((current) => ({ ...current, [key]: value }));
    setErrors((current) => ({ ...current, [key]: undefined }));
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    if (action.isPending) return;
    const problems = validateWish(form, today, bought);
    setErrors(problems);
    setMessage(undefined);
    if (Object.values(problems).some(Boolean)) return;
    const body = toInput(form, bought);
    action.mutate(item ? { type: "update", id: item.id, body } : { type: "create", body }, {
      onSuccess: () => {
        if (!item && next.current) {
          setSaved(`„${body.name}“ gespeichert. Nächster Wunsch:`);
          // Keep the date and priority: an old list is usually typed in with similar values
          setForm((current) => ({ ...emptyWishForm(current.addedOn), priority: current.priority }));
          nameRef.current?.focus();
          return;
        }
        onDone(item ? `„${body.name}“ gespeichert.` : `„${body.name}“ hinzugefügt.`);
      },
      onError: (failure) => {
        if (failure instanceof ApiError) setErrors(serverWishErrors(failure.fieldErrors()));
        setMessage(errorMessage(failure));
      },
    });
  }

  const counted = parseAmountInput(form.price);

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      {saved && (
        <p className="app-status" role="status">
          {saved}
        </p>
      )}
      <Field label="Name" error={errors.name}>
        {(control) => (
          <Input
            {...control}
            ref={nameRef}
            required
            maxLength={NAME_MAX}
            autoComplete="off"
            value={form.name}
            onChange={(event) => set("name", event.target.value)}
          />
        )}
      </Field>
      <div className="app-form__row">
        <Field label="Preis" error={errors.price}>
          {(control) => (
            <AmountInput
              {...control}
              required
              placeholder="0,00"
              value={form.price}
              onChange={(event) => set("price", event.target.value)}
            />
          )}
        </Field>
        <Field
          label="Erwarteter Preis (optional)"
          error={errors.expectedPrice}
          help="Wenn du mit weniger rechnest, z. B. Angebot oder gebraucht."
        >
          {(control) => (
            <AmountInput
              {...control}
              placeholder={counted === null ? "" : amountText(counted)}
              value={form.expectedPrice}
              onChange={(event) => set("expectedPrice", event.target.value)}
            />
          )}
        </Field>
      </div>
      <div className="ff-field">
        <span className="ff-field__label">Priorität</span>
        <Segmented
          label="Priorität"
          options={PRIORITIES.map((value) => ({ value, label: PRIORITY_LABEL[value] }))}
          value={form.priority}
          onChange={(value) => set("priority", value)}
        />
      </div>
      <Field label="Seit" error={errors.addedOn}>
        {(control) => (
          <Input
            {...control}
            type="date"
            max={today}
            value={form.addedOn}
            onChange={(event) => set("addedOn", event.target.value)}
          />
        )}
      </Field>
      <Field label="Grund (optional)" error={errors.reason}>
        {(control) => (
          <Input
            {...control}
            maxLength={REASON_MAX}
            autoComplete="off"
            value={form.reason}
            onChange={(event) => set("reason", event.target.value)}
          />
        )}
      </Field>
      <Field label="Link (optional)" error={errors.url}>
        {(control) => (
          <Input
            {...control}
            type="url"
            inputMode="url"
            placeholder="https://"
            autoComplete="off"
            value={form.url}
            onChange={(event) => set("url", event.target.value)}
          />
        )}
      </Field>
      <Field label="Notiz (optional)" error={errors.note}>
        {(control) => (
          <textarea
            {...control}
            className="ff-input app-textarea"
            rows={2}
            maxLength={NOTE_MAX}
            value={form.note}
            onChange={(event) => set("note", event.target.value)}
          />
        )}
      </Field>
      <label className="app-check">
        <input
          type="checkbox"
          checked={form.excludeFromExpenses}
          onChange={(event) => set("excludeFromExpenses", event.target.checked)}
        />
        Nicht in Ausgaben einbeziehen
      </label>
      {bought && (
        <div className="app-form__row">
          <Field label="Bezahlt" error={errors.paidPrice}>
            {(control) => (
              <AmountInput
                {...control}
                value={form.paidPrice}
                onChange={(event) => set("paidPrice", event.target.value)}
              />
            )}
          </Field>
          <Field label="Gekauft am" error={errors.boughtOn}>
            {(control) => (
              <Input
                {...control}
                type="date"
                max={today}
                value={form.boughtOn}
                onChange={(event) => set("boughtOn", event.target.value)}
              />
            )}
          </Field>
        </div>
      )}
      <Alert message={message} />
      <div className="app-form__actions">
        <Button
          type="submit"
          variant="primary"
          disabled={action.isPending}
          onClick={() => (next.current = false)}
        >
          Speichern
        </Button>
        {!item && (
          <Button type="submit" disabled={action.isPending} onClick={() => (next.current = true)}>
            Speichern & nächstes
          </Button>
        )}
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}

// --- buy / drop ------------------------------------------------------------------------------------------------------

/** "Gekauft" dialog: paid price prefilled with the counted price, date today. */
export function BuyForm({ item, today, onDone }: { item: WishItem; today: string; onDone: Done }) {
  const action = useWishAction();
  const [paid, setPaid] = useState(amountText(item.countedPrice));
  const [date, setDate] = useState(today);
  const [errors, setErrors] = useState<{ paid?: string; date?: string }>({});
  const [message, setMessage] = useState<string>();

  function submit(event: FormEvent) {
    event.preventDefault();
    if (action.isPending) return;
    const paidPrice = parseNonNegative(paid);
    const problems = {
      paid: paidPrice === null ? "Betrag ab 0 €." : undefined,
      date: closingDateError(date, item.addedOn, today),
    };
    setErrors(problems);
    if (paidPrice === null || problems.date) return;
    action.mutate(
      { type: "buy", id: item.id, paidPrice, closedOn: date },
      {
        onSuccess: () => onDone(`„${item.name}“ als gekauft markiert.`),
        onError: (failure) => setMessage(errorMessage(failure)),
      },
    );
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <p className="text-small ff-muted">
        Listenpreis {formatAmount(cents(item.price))} · seit {item.ageText} auf der Liste
      </p>
      <Field label="Bezahlt" error={errors.paid}>
        {(control) => (
          <AmountInput
            {...control}
            value={paid}
            onChange={(event) => {
              setPaid(event.target.value);
              setErrors((current) => ({ ...current, paid: undefined }));
            }}
          />
        )}
      </Field>
      <Field label="Gekauft am" error={errors.date}>
        {(control) => (
          <Input
            {...control}
            type="date"
            min={item.addedOn}
            max={today}
            value={date}
            onChange={(event) => {
              setDate(event.target.value);
              setErrors((current) => ({ ...current, date: undefined }));
            }}
          />
        )}
      </Field>
      <p className="text-small ff-muted">Es wird keine Buchung angelegt.</p>
      <Alert message={message} />
      <div className="app-form__actions">
        <Button type="submit" variant="primary" disabled={action.isPending}>
          Als gekauft markieren
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}

/** "Verwerfen" dialog: date (today), optional reason. */
export function DropForm({ item, today, onDone }: { item: WishItem; today: string; onDone: Done }) {
  const action = useWishAction();
  const [date, setDate] = useState(today);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string>();
  const [message, setMessage] = useState<string>();

  function submit(event: FormEvent) {
    event.preventDefault();
    if (action.isPending) return;
    const problem = closingDateError(date, item.addedOn, today);
    setError(problem);
    if (problem) return;
    action.mutate(
      { type: "drop", id: item.id, closedOn: date, dropReason: reason.trim() || undefined },
      {
        onSuccess: () => onDone(`„${item.name}“ verworfen.`),
        onError: (failure) => setMessage(errorMessage(failure)),
      },
    );
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <Field label="Verworfen am" error={error}>
        {(control) => (
          <Input
            {...control}
            type="date"
            min={item.addedOn}
            max={today}
            value={date}
            onChange={(event) => {
              setDate(event.target.value);
              setError(undefined);
            }}
          />
        )}
      </Field>
      <Field label="Grund (optional)">
        {(control) => (
          <Input
            {...control}
            maxLength={REASON_MAX}
            autoComplete="off"
            value={reason}
            onChange={(event) => setReason(event.target.value)}
          />
        )}
      </Field>
      <Alert message={message} />
      <div className="app-form__actions">
        <Button type="submit" variant="primary" disabled={action.isPending}>
          Verwerfen
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}

// --- settings --------------------------------------------------------------------------------------------------------

export function SettingsFormView({
  settings,
  trees,
  onDone,
}: {
  settings: WishlistSettings;
  trees: CategoryTrees;
  onDone: Done;
}) {
  const save = useSaveSettings();
  const [form, setForm] = useState<SettingsForm>({
    noticeDays: String(settings.noticeDays),
    longDays: String(settings.longDays),
    categoryId: settings.plannedCategoryId === undefined ? "" : String(settings.plannedCategoryId),
  });
  const [errors, setErrors] = useState<SettingsErrors>({});
  const [message, setMessage] = useState<string>();
  const set = (key: keyof SettingsForm, value: string) => {
    setForm((current) => ({ ...current, [key]: value }));
    setErrors({});
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return;
    const problems = validateSettings(form);
    setErrors(problems);
    if (Object.values(problems).some(Boolean)) return;
    save.mutate(toSettings(form), {
      onSuccess: () => onDone("Einstellungen gespeichert."),
      onError: (failure) => setMessage(errorMessage(failure)),
    });
  }

  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <div className="app-form__row">
        <Field label="„lange“ ab Tagen" error={errors.noticeDays}>
          {(control) => (
            <Input
              {...control}
              inputMode="numeric"
              max={DAYS_MAX}
              value={form.noticeDays}
              onChange={(event) => set("noticeDays", event.target.value)}
            />
          )}
        </Field>
        <Field label="„sehr lange“ ab Tagen" error={errors.longDays}>
          {(control) => (
            <Input
              {...control}
              inputMode="numeric"
              max={DAYS_MAX}
              value={form.longDays}
              onChange={(event) => set("longDays", event.target.value)}
            />
          )}
        </Field>
      </div>
      <Field
        label="Kategorie für geplante Ausgaben"
        help="Die offenen Wünsche erscheinen im aktuellen Monat als markierte Zeile „Wunschliste (geplant)“ unter dieser Kategorie. Keine = keine geplante Zeile."
      >
        {(control) => (
          <Select
            {...control}
            value={form.categoryId}
            onChange={(event) => set("categoryId", event.target.value)}
          >
            <option value="">keine</option>
            {expenseCategoryOptions(trees, settings.plannedCategoryId).map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </Select>
        )}
      </Field>
      <Alert message={message} />
      <div className="app-form__actions">
        <Button type="submit" variant="primary" disabled={save.isPending}>
          Speichern
        </Button>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}
