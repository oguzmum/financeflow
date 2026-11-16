import { useId, useState } from "react";
import type { Account, CategoryTrees } from "../../api/types";
import { AmountInput, CategoryChip, Field, Input, Segmented, Select } from "../../components";
import { MINUS } from "../../lib/format";
import {
  type BookingForm,
  type CategoryInfo,
  type FormErrors,
  accountOptions,
  categoryOptions,
  changeKind,
} from "./model";

const CAPTURE_KINDS = [
  { value: "expense", label: "Ausgabe" },
  { value: "income", label: "Einnahme" },
  { value: "transfer", label: "Umbuchung" },
] as const;

const DIRECTIONS = [
  { value: "increase", label: "Saldo erhöhen" },
  { value: "decrease", label: "Saldo senken" },
] as const;

type Props = {
  form: BookingForm;
  onChange: (form: BookingForm) => void;
  errors: FormErrors;
  accounts: readonly Account[];
  trees: CategoryTrees;
  /** `capture`: hero amount and category chips (mobile-first); `edit`: plain fields plus the description. */
  variant: "capture" | "edit";
  /** Capture only: the most-used categories for the current kind. */
  chips?: readonly CategoryInfo[];
  /** Edit only: the IDs the booking had, so a closed account or archived category stays selectable. */
  keep?: { accountId?: string; toAccountId?: string; categoryId?: string };
};

/** The fields of a booking, shared by the capture sheet and the edit panel (WP-18). */
export function BookingFields({
  form,
  onChange,
  errors,
  accounts,
  trees,
  variant,
  chips = [],
  keep = {},
}: Props) {
  const set = (patch: Partial<BookingForm>) => onChange({ ...form, ...patch });
  const isCategoryKind = form.kind === "income" || form.kind === "expense";

  return (
    <>
      {form.kind === "correction" ? (
        <Segmented
          label="Richtung"
          options={DIRECTIONS}
          value={form.direction}
          onChange={(direction) => set({ direction })}
        />
      ) : (
        <Segmented
          label="Buchungsart"
          options={CAPTURE_KINDS}
          value={form.kind}
          colorByKind
          onChange={(kind) => onChange(changeKind(form, kind))}
        />
      )}

      {variant === "capture" ? (
        <HeroAmount form={form} error={errors.amount} onChange={(amount) => set({ amount })} />
      ) : (
        <Field label="Betrag" error={errors.amount}>
          {(control) => (
            <AmountInput
              {...control}
              value={form.amount}
              onChange={(event) => set({ amount: event.target.value })}
            />
          )}
        </Field>
      )}

      {isCategoryKind && (
        <CategoryPicker
          form={form}
          trees={trees}
          error={errors.categoryId}
          chips={variant === "capture" ? chips : []}
          keepId={keep.categoryId}
          onChange={(categoryId) => set({ categoryId })}
        />
      )}

      {form.kind === "transfer" ? (
        <div className="app-transfer">
          <AccountField
            label="Von"
            value={form.accountId}
            error={errors.accountId}
            accounts={accounts}
            keepId={keep.accountId}
            onChange={(accountId) => set({ accountId })}
          />
          <span className="app-transfer__arrow" aria-hidden="true">
            →
          </span>
          <AccountField
            label="Nach"
            value={form.toAccountId}
            error={errors.toAccountId}
            accounts={accounts}
            keepId={keep.toAccountId}
            placeholder="Konto wählen"
            onChange={(toAccountId) => set({ toAccountId })}
          />
        </div>
      ) : (
        <div className="ff-capture__row">
          <AccountField
            label="Konto"
            value={form.accountId}
            error={errors.accountId}
            accounts={accounts}
            keepId={keep.accountId}
            onChange={(accountId) => set({ accountId })}
          />
          <DateField value={form.date} error={errors.date} onChange={(date) => set({ date })} />
        </div>
      )}

      {form.kind === "transfer" ? (
        <div className="ff-capture__row">
          <DateField value={form.date} error={errors.date} onChange={(date) => set({ date })} />
          <NoteField value={form.note} onChange={(note) => set({ note })} />
        </div>
      ) : (
        <NoteField value={form.note} onChange={(note) => set({ note })} />
      )}

      {variant === "edit" && (
        <Field label="Beschreibung">
          {(control) => (
            <textarea
              {...control}
              className="ff-input app-textarea"
              rows={3}
              maxLength={2000}
              placeholder="optional, bis 2.000 Zeichen"
              value={form.description}
              onChange={(event) => set({ description: event.target.value })}
            />
          )}
        </Field>
      )}
    </>
  );
}

/** The big amount of the capture sheet: sign by kind, decimal keypad, focused on open. */
function HeroAmount({
  form,
  error,
  onChange,
}: {
  form: BookingForm;
  error?: string;
  onChange: (amount: string) => void;
}) {
  const id = useId();
  const sign = form.kind === "expense" ? MINUS : form.kind === "income" ? "+" : "";
  return (
    <div className={`ff-field${error ? " ff-field--error" : ""}`}>
      <label className="ff-capture__amount app-hero" htmlFor={id}>
        {sign && (
          <span aria-hidden="true" className={`ff-amount--${form.kind}`}>
            {sign}
          </span>
        )}
        <input
          id={id}
          aria-label="Betrag"
          className="app-hero__input"
          type="text"
          inputMode="decimal"
          autoComplete="off"
          // The sheet exists to type an amount (QA-11)
          autoFocus
          placeholder="0,00"
          value={form.amount}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-error` : undefined}
          onChange={(event) => onChange(event.target.value)}
        />
        <span className="cur" aria-hidden="true">
          €
        </span>
      </label>
      {error && (
        <span id={`${id}-error`} className="ff-field__help" role="alert">
          {error}
        </span>
      )}
    </div>
  );
}

function CategoryPicker({
  form,
  trees,
  error,
  chips,
  keepId,
  onChange,
}: {
  form: BookingForm;
  trees: CategoryTrees;
  error?: string;
  chips: readonly CategoryInfo[];
  keepId?: string;
  onChange: (categoryId: string) => void;
}) {
  const [showAll, setShowAll] = useState(false);
  const chosenIsChip = chips.some((chip) => String(chip.id) === form.categoryId);
  const showSelect = chips.length === 0 || showAll || (form.categoryId !== "" && !chosenIsChip);
  const groups = categoryOptions(trees, form.kind, keepId);

  return (
    <Field
      label="Kategorie"
      error={error}
      help={chips.length > 0 && !showSelect ? "Die meistgenutzten der letzten 90 Tage." : undefined}
    >
      {(control) => (
        <>
          {chips.length > 0 && (
            <div className="ff-capture__chips">
              {chips.map((chip) => (
                <CategoryChip
                  key={chip.id}
                  main={chip.main}
                  sub={chip.sub}
                  costType={chip.costType ?? "variable"}
                  pressed={String(chip.id) === form.categoryId}
                  onClick={() => onChange(String(chip.id))}
                />
              ))}
              {!showSelect && (
                <button type="button" className="ff-chip" onClick={() => setShowAll(true)}>
                  Alle Kategorien …
                </button>
              )}
            </div>
          )}
          {showSelect && (
            <Select
              {...control}
              value={form.categoryId}
              onChange={(event) => onChange(event.target.value)}
            >
              <option value="">Kategorie wählen</option>
              {groups.map((group) => (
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
        </>
      )}
    </Field>
  );
}

function AccountField({
  label,
  value,
  error,
  accounts,
  keepId,
  placeholder,
  onChange,
}: {
  label: string;
  value: string;
  error?: string;
  accounts: readonly Account[];
  keepId?: string;
  placeholder?: string;
  onChange: (value: string) => void;
}) {
  return (
    <Field label={label} error={error}>
      {(control) => (
        <Select {...control} value={value} onChange={(event) => onChange(event.target.value)}>
          {(value === "" || placeholder) && (
            <option value="">{placeholder ?? "Konto wählen"}</option>
          )}
          {accountOptions(accounts, { keepId }).map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
}

function DateField({
  value,
  error,
  onChange,
}: {
  value: string;
  error?: string;
  onChange: (value: string) => void;
}) {
  return (
    <Field label="Datum" error={error}>
      {(control) => (
        <Input
          {...control}
          type="date"
          required
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </Field>
  );
}

function NoteField({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  return (
    <Field label="Notiz">
      {(control) => (
        <Input
          {...control}
          placeholder="optional"
          maxLength={200}
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </Field>
  );
}
