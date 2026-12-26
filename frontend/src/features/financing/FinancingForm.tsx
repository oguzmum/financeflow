import { type FormEvent, useState } from "react";
import { ApiError } from "../../api/errors";
import { useAccounts, useCategories } from "../../api/queries";
import type { Account, CategoryTrees, Financing, FinancingPreview } from "../../api/types";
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
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { newUuid } from "../../lib/uuid";
import { accountOptions, categoryOptions } from "../bookings/model";
import { useCreateFinancing, usePreview } from "./api";
import {
  type FinancingErrors,
  type FinancingForm as Form,
  NAME_MAX,
  NOTE_MAX,
  emptyFinancingForm,
  serverFinancingField,
  validateFinancingForm,
} from "./model";

type Props = { onDone: (created?: Financing) => void };

/** "Finanzierung anlegen": loads accounts and categories, then shows the form. */
export function CreateFinancingForm({ onDone }: Props) {
  const accounts = useAccounts();
  const categories = useCategories();
  if (accounts.isError || categories.isError) {
    return (
      <ErrorState title="Konten oder Kategorien nicht geladen">
        Ohne sie lässt sich keine Finanzierung anlegen. Bitte später nochmal versuchen.
      </ErrorState>
    );
  }
  if (!accounts.data || !categories.data) return <LoadingState />;
  return <Loaded accounts={accounts.data} trees={categories.data} onDone={onDone} />;
}

function Loaded({
  accounts,
  trees,
  onDone,
}: Props & { accounts: readonly Account[]; trees: CategoryTrees }) {
  const [form, setForm] = useState<Form>(() => {
    const open = accounts.filter((account) => !account.closedOn);
    const preset = open.find((account) => account.kind === "checking") ?? open[0];
    return emptyFinancingForm(preset ? String(preset.id) : "");
  });
  const [errors, setErrors] = useState<FinancingErrors>({});
  const [message, setMessage] = useState<string>();
  // One key per opened form (QA-12): a retry after a timeout never creates a second financing
  const [key, setKey] = useState(newUuid);
  const save = useCreateFinancing(key);

  // Live preview: only once every required field parses; debounced so typing doesn't fire a request per key
  // (debounced as JSON: the parsed object is new on every render)
  const once = form.mode === "once";
  const draft = once ? undefined : validateFinancingForm(form).input;
  const settled = useDebounced(draft && JSON.stringify(draft), 300);
  const preview = usePreview(settled === undefined ? undefined : JSON.parse(settled));

  const set = (patch: Partial<Form>) => {
    setForm((current) => ({ ...current, ...patch }));
    setErrors({});
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    if (save.isPending) return;
    const result = validateFinancingForm(form);
    if (result.errors) {
      setErrors(result.errors);
      setMessage("Nicht angelegt. Bitte die markierten Felder prüfen.");
      return;
    }
    setErrors({});
    setMessage(undefined);
    save.mutate(result.input, {
      onSuccess: (created) => onDone(created),
      onError: (error) => {
        if (!(error instanceof ApiError) || !error.problem) {
          setMessage(
            "Keine Verbindung. Einfach nochmal anlegen, es entsteht keine doppelte Finanzierung.",
          );
        } else if (error.code === "CAPTURE_KEY_REUSED") {
          setKey(newUuid());
          setMessage(
            "Diese Finanzierung wurde schon vorher angelegt, mit dem alten Inhalt. Bitte in der Liste prüfen.",
          );
        } else {
          const field = serverFinancingField(error.message);
          if (field) setErrors({ [field]: error.message });
          setMessage(field ? "Nicht angelegt." : error.message);
        }
      },
    });
  }

  const accountChoices = accountOptions(accounts);
  return (
    <form className="app-form" noValidate onSubmit={submit}>
      <Segmented
        label="Art der Rückzahlung"
        options={[
          { value: "installments", label: "Monatliche Raten" },
          { value: "once", label: "Einmalzahlung" },
        ]}
        value={form.mode}
        onChange={(mode) => set({ mode })}
      />
      <Field label="Name" error={errors.name}>
        {(control) => (
          <Input
            {...control}
            required
            maxLength={NAME_MAX}
            autoComplete="off"
            placeholder={once ? "z. B. BAföG" : "z. B. Auto, Baufinanzierung"}
            value={form.name}
            onChange={(event) => set({ name: event.target.value })}
          />
        )}
      </Field>
      <div className="ff-capture__row">
        <Field label="Zahlt von Konto" error={errors.accountId}>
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
        <Field label="Kategorie" error={errors.categoryId}>
          {(control) => (
            <Select
              {...control}
              value={form.categoryId}
              onChange={(event) => set({ categoryId: event.target.value })}
            >
              <option value="">Kategorie wählen</option>
              {categoryOptions(trees, "expense").map((group) => (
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
      </div>
      {once ? (
        <div className="ff-capture__row">
          <Field label="Betrag" error={errors.principal}>
            {(control) => (
              <AmountInput
                {...control}
                placeholder="0,00"
                value={form.principal}
                onChange={(event) => set({ principal: event.target.value })}
              />
            )}
          </Field>
          <Field
            label="Fällig am"
            error={errors.firstDueDate}
            help="Zählt in der Prognose im Monat der Fälligkeit."
          >
            {(control) => (
              <Input
                {...control}
                type="date"
                required
                value={form.firstDueDate}
                onChange={(event) => set({ firstDueDate: event.target.value })}
              />
            )}
          </Field>
        </div>
      ) : (
        <>
          <div className="ff-capture__row">
            <Field label="Darlehensbetrag" error={errors.principal}>
              {(control) => (
                <AmountInput
                  {...control}
                  placeholder="0,00"
                  value={form.principal}
                  onChange={(event) => set({ principal: event.target.value })}
                />
              )}
            </Field>
            <Field label="Sollzins p. a." error={errors.interestRate} help="0 für 0-%-Finanzierung">
              {(control) => (
                <div className="ff-input-wrap">
                  <Input
                    {...control}
                    inputMode="decimal"
                    autoComplete="off"
                    className="ff-input--amount"
                    placeholder="0,00"
                    value={form.interestRate}
                    onChange={(event) => set({ interestRate: event.target.value })}
                  />
                  <span className="ff-input-wrap__suffix" aria-hidden="true">
                    %
                  </span>
                </div>
              )}
            </Field>
            <Field label="Monatliche Rate" error={errors.installment}>
              {(control) => (
                <AmountInput
                  {...control}
                  placeholder="0,00"
                  value={form.installment}
                  onChange={(event) => set({ installment: event.target.value })}
                />
              )}
            </Field>
          </div>
          <div className="ff-capture__row">
            <Field
              label="Erste Rate"
              error={errors.firstDueDate}
              help="Legt den Tag im Monat fest."
            >
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  required
                  value={form.firstDueDate}
                  onChange={(event) => set({ firstDueDate: event.target.value })}
                />
              )}
            </Field>
            <Field label="Schlussrate am" error={errors.lastDueDate} help="Leer: bis abbezahlt">
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  value={form.lastDueDate}
                  onChange={(event) => set({ lastDueDate: event.target.value })}
                />
              )}
            </Field>
          </div>
          <div className="ff-capture__row">
            <Field label="Ende Zinsbindung" error={errors.fixedRateEnd} help="optional">
              {(control) => (
                <Input
                  {...control}
                  type="date"
                  value={form.fixedRateEnd}
                  onChange={(event) => set({ fixedRateEnd: event.target.value })}
                />
              )}
            </Field>
            <Field
              label="Anschlusszins (Annahme)"
              error={errors.followUpRate}
              help="Wird als Annahme markiert."
            >
              {(control) => (
                <div className="ff-input-wrap">
                  <Input
                    {...control}
                    inputMode="decimal"
                    autoComplete="off"
                    className="ff-input--amount"
                    placeholder="z. B. 4,00"
                    value={form.followUpRate}
                    onChange={(event) => set({ followUpRate: event.target.value })}
                  />
                  <span className="ff-input-wrap__suffix" aria-hidden="true">
                    %
                  </span>
                </div>
              )}
            </Field>
          </div>
          <Field
            label="Restschuld heute laut Bank"
            error={errors.remainingToday}
            help="Nur bei einem laufenden Kredit: korrigiert den berechneten Stand."
          >
            {(control) => (
              <AmountInput
                {...control}
                placeholder="optional"
                value={form.remainingToday}
                onChange={(event) => set({ remainingToday: event.target.value })}
              />
            )}
          </Field>
          <p className="text-small app-so-info" role="note">
            Läuft die Rate schon als Dauerauftrag? Den bitte beenden.
          </p>
        </>
      )}
      <Field label="Notiz" error={errors.note}>
        {(control) => (
          <Input
            {...control}
            placeholder="optional, z. B. Vertragsnummer"
            maxLength={NOTE_MAX}
            value={form.note}
            onChange={(event) => set({ note: event.target.value })}
          />
        )}
      </Field>
      {!once && (
        <PreviewBox
          ready={draft !== undefined}
          data={preview.data}
          error={preview.isError ? preview.error : undefined}
          loading={preview.isFetching}
        />
      )}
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

/** Live preview (computed by the server): payoff date, last payment or balloon, total interest. */
function PreviewBox({
  ready,
  data,
  error,
  loading,
}: {
  ready: boolean;
  data?: FinancingPreview;
  error?: unknown;
  loading: boolean;
}) {
  let content;
  if (!ready) {
    content = (
      <p className="text-small ff-muted app-hint">
        Vorschau erscheint, sobald Betrag, Zins, Rate und erste Rate ausgefüllt sind.
      </p>
    );
  } else if (error) {
    content = (
      <p className="text-small app-fin-preview__error app-hint">
        {error instanceof ApiError ? error.message : "Vorschau nicht verfügbar."}
      </p>
    );
  } else if (!data) {
    content = <p className="text-small ff-muted app-hint">Berechnet …</p>;
  } else {
    const last = data.lastPayment;
    content = (
      <dl className="app-fin-preview__list">
        <div>
          <dt className="text-small ff-muted">Abbezahlt</dt>
          <dd className="text-body-strong">{formatDate(data.payoffDate)}</dd>
          <dd className="text-small ff-muted">
            {data.payments === 1 ? "1 Zahlung" : `${data.payments} Zahlungen`}
          </dd>
        </div>
        <div>
          <dt className="text-small ff-muted">{last.balloon ? "Schlussrate" : "Letzte Rate"}</dt>
          <dd className="text-body-strong">{formatAmount(cents(last.payment), "transfer")}</dd>
          <dd className="text-small ff-muted">am {formatDate(last.dueDate)}</dd>
        </div>
        <div>
          <dt className="text-small ff-muted">Zinsen gesamt</dt>
          <dd className="text-body-strong">
            {formatAmount(cents(data.totalInterest), "transfer")}
          </dd>
          {data.assumed && <dd className="text-small ff-muted">mit Annahme</dd>}
        </div>
      </dl>
    );
  }
  return (
    <section
      className="app-fin-preview"
      aria-label="Vorschau"
      aria-live="polite"
      aria-busy={loading}
    >
      <h3 className="text-label app-hint">Vorschau</h3>
      {content}
    </section>
  );
}
