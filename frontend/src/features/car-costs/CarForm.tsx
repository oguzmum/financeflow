import { type FormEvent, type ReactNode, useId, useRef, useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import { AmountInput, Button, Field, Icon, Input, Segmented, Select } from "../../components";
import { formatCents, cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { useCarAction, usePreview } from "./api";
import {
  ACQUISITIONS,
  ACQUISITION_LABEL,
  BODIES,
  BODY_LABEL,
  type Car,
  type CarErrors,
  type CarForm,
  type CarSettings,
  type CustomField,
  DRIVES,
  DRIVE_LABEL,
  MAX_COST_ITEMS,
  MAX_FIELDS,
  TRANSMISSION_LABEL,
  carName,
  centsToInput,
  emptyCarForm,
  formFromCar,
  nextCarForm,
  oneOffText,
  permilleShort,
  rangeText,
  serverCarErrors,
  standardAsOffer,
  standardSummary,
  toCarInput,
} from "./model";
import { BreakdownBar } from "./parts";

type Props = {
  /** absent = a new car */
  car?: Car;
  settings: CarSettings;
  fields: readonly CustomField[];
  /** existing makes, for the suggestions */
  makes: readonly string[];
  onManageFields: () => void;
  onDone: (message?: string) => void;
};

/** A labelled input with a unit after it (km, l, kWh, %, €). */
function UnitInput({
  label,
  unit,
  value,
  onChange,
  error,
  help,
  placeholder,
}: {
  label: string;
  unit: string;
  value: string;
  onChange: (value: string) => void;
  error?: string;
  help?: ReactNode;
  placeholder?: string;
}) {
  return (
    <Field label={label} error={error} help={help}>
      {(control) => (
        <div className="ff-input-wrap">
          <Input
            {...control}
            inputMode="decimal"
            autoComplete="off"
            className="ff-input--amount"
            style={{ paddingRight: `calc(${unit.length}ch + 20px)` }}
            placeholder={placeholder}
            value={value}
            onChange={(event) => onChange(event.target.value)}
          />
          <span className="ff-input-wrap__suffix" aria-hidden="true">
            {unit}
          </span>
        </div>
      )}
    </Field>
  );
}

function Money({
  label,
  value,
  onChange,
  error,
  help,
  placeholder,
}: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  error?: string;
  help?: ReactNode;
  placeholder?: string;
}) {
  return (
    <Field label={label} error={error} help={help}>
      {(control) => (
        <AmountInput
          {...control}
          placeholder={placeholder ?? "0,00"}
          value={value}
          onChange={(event) => onChange(event.target.value)}
        />
      )}
    </Field>
  );
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <fieldset className="app-car-form__section">
      <legend className="text-label ff-muted">{title}</legend>
      {children}
    </fieldset>
  );
}

/**
 * Create or edit a car (WP-47): vehicle, drive and consumption (fields of the chosen drive only), price and acquisition
 * (Standard read-only with "eigenes Angebot eintragen", or the fields of the own offer), running costs, custom fields
 * and a live preview computed by the server. "Speichern & nächstes" keeps make, dealer and the running costs.
 */
export function CarFormView({ car, settings, fields, makes, onManageFields, onDone }: Props) {
  const action = useCarAction();
  const [form, setForm] = useState<CarForm>(() => (car ? formFromCar(car.data) : emptyCarForm()));
  const [errors, setErrors] = useState<CarErrors>({});
  const [message, setMessage] = useState<string>();
  const [saved, setSaved] = useState<string>();
  const [showOverride, setShowOverride] = useState(() => form.installmentOverride !== "");
  const next = useRef(false);
  const makeRef = useRef<HTMLInputElement>(null);
  const makesId = useId();

  const debounced = useDebounced(form, 400);
  const previewInput = toCarInput(debounced, fields).input ?? null;
  const preview = usePreview(previewInput);

  const set = <K extends keyof CarForm>(key: K, value: CarForm[K]) => {
    setForm((current) => ({ ...current, [key]: value }));
    setErrors((current) => ({ ...current, [key]: undefined }));
  };
  const setAcq = (key: keyof CarForm, value: string, errorKey: string) => {
    setForm((current) => ({ ...current, [key]: value }));
    setErrors((current) => ({ ...current, [errorKey]: undefined }));
  };

  function submit(event: FormEvent) {
    event.preventDefault();
    if (action.isPending) return;
    const parsed = toCarInput(form, fields);
    setErrors(parsed.errors);
    setMessage(undefined);
    setSaved(undefined);
    if (!parsed.input) {
      setMessage("Bitte die markierten Felder prüfen.");
      return;
    }
    const input = parsed.input;
    action.mutate(car ? { type: "update", id: car.id, input } : { type: "create", input }, {
      onSuccess: () => {
        const name = carName(input);
        if (!car && next.current) {
          setSaved(`„${name}“ gespeichert. Nächstes Auto:`);
          setForm((current) => nextCarForm(current));
          setShowOverride(false);
          makeRef.current?.focus();
          return;
        }
        onDone(car ? `„${name}“ gespeichert.` : `„${name}“ hinzugefügt.`);
      },
      onError: (failure) => {
        if (failure instanceof ApiError)
          setErrors(serverCarErrors(failure.fieldErrors(), input.customValues ?? []));
        setMessage(errorMessage(failure));
      },
    });
  }

  const details = preview.data?.details;
  const key = preview.data?.keyFigures;
  const burns = form.drive !== "electric";
  const charges = form.drive !== "combustion";
  const resaleHelp = `leer = Standard ${permilleShort(settings.defaultResalePermille)}`;

  return (
    <form className="app-form app-car-form" noValidate onSubmit={submit}>
      {saved && (
        <p className="app-status" role="status">
          {saved}
        </p>
      )}

      <Section title="FAHRZEUG">
        <div className="app-form__row">
          <Field label="Marke" error={errors.make}>
            {(control) => (
              <Input
                {...control}
                ref={makeRef}
                list={makesId}
                maxLength={40}
                autoComplete="off"
                value={form.make}
                onChange={(event) => set("make", event.target.value)}
              />
            )}
          </Field>
          <datalist id={makesId}>
            {makes.map((make) => (
              <option key={make} value={make} />
            ))}
          </datalist>
          <Field label="Modell" error={errors.model}>
            {(control) => (
              <Input
                {...control}
                maxLength={60}
                autoComplete="off"
                value={form.model}
                onChange={(event) => set("model", event.target.value)}
              />
            )}
          </Field>
          <Field label="Variante" error={errors.variant}>
            {(control) => (
              <Input
                {...control}
                maxLength={60}
                autoComplete="off"
                value={form.variant}
                onChange={(event) => set("variant", event.target.value)}
              />
            )}
          </Field>
        </div>
        <div className="app-form__row">
          <Field label="Händler" error={errors.dealer}>
            {(control) => (
              <Input
                {...control}
                maxLength={60}
                autoComplete="off"
                value={form.dealer}
                onChange={(event) => set("dealer", event.target.value)}
              />
            )}
          </Field>
          <Field label="Link zum Angebot" error={errors.offerUrl}>
            {(control) => (
              <Input
                {...control}
                type="url"
                inputMode="url"
                placeholder="https://"
                autoComplete="off"
                value={form.offerUrl}
                onChange={(event) => set("offerUrl", event.target.value)}
              />
            )}
          </Field>
        </div>
        <div className="app-form__row">
          <div className="ff-field">
            <span className="ff-field__label">Zustand</span>
            <Segmented
              label="Zustand"
              options={[
                { value: "new", label: "neu" },
                { value: "used", label: "gebraucht" },
              ]}
              value={form.condition}
              onChange={(value) => set("condition", value)}
            />
          </div>
          {form.condition === "used" && (
            <>
              <Field label="Erstzulassung" error={errors.firstRegistration}>
                {(control) => (
                  <Input
                    {...control}
                    placeholder="MM/JJJJ"
                    autoComplete="off"
                    value={form.firstRegistration}
                    onChange={(event) => set("firstRegistration", event.target.value)}
                  />
                )}
              </Field>
              <UnitInput
                label="km-Stand"
                unit="km"
                value={form.mileageKm}
                error={errors.mileageKm}
                onChange={(value) => set("mileageKm", value)}
              />
            </>
          )}
        </div>
      </Section>

      <Section title="ANTRIEB & FAHRZEUGDATEN">
        <Segmented
          label="Antrieb"
          options={DRIVES.map((value) => ({ value, label: DRIVE_LABEL[value] }))}
          value={form.drive}
          onChange={(value) => set("drive", value)}
        />
        <div className="app-form__row">
          {burns && (
            <UnitInput
              label={form.drive === "plugin_hybrid" ? "Verbrauch Benzin" : "Verbrauch"}
              unit="l/100 km"
              value={form.fuelConsumption}
              error={errors.fuelConsumption}
              onChange={(value) => set("fuelConsumption", value)}
            />
          )}
          {charges && (
            <UnitInput
              label={form.drive === "plugin_hybrid" ? "Verbrauch Strom" : "Verbrauch"}
              unit="kWh/100 km"
              value={form.electricConsumption}
              error={errors.electricConsumption}
              onChange={(value) => set("electricConsumption", value)}
            />
          )}
          {form.drive === "plugin_hybrid" && (
            <UnitInput
              label="Elektrischer Anteil"
              unit="%"
              value={form.electricShare}
              error={errors.electricSharePercent}
              help="der gefahrenen km"
              onChange={(value) => set("electricShare", value)}
            />
          )}
        </div>
        <div className="app-form__row">
          {burns && (
            <UnitInput
              label="Tank"
              unit="l"
              value={form.tankLiters}
              error={errors.tankLiters}
              onChange={(value) => set("tankLiters", value)}
            />
          )}
          {charges && (
            <UnitInput
              label="Akku netto"
              unit="kWh"
              value={form.batteryKwh}
              error={errors.batteryKwh}
              onChange={(value) => set("batteryKwh", value)}
            />
          )}
          <UnitInput
            label="Leistung"
            unit="PS"
            value={form.powerHp}
            error={errors.powerHp}
            onChange={(value) => set("powerHp", value)}
          />
        </div>
        {key && (key.rangeElectricKm !== undefined || key.rangeFuelKm !== undefined) && (
          <p className="text-small ff-muted app-hint">Reichweite: {rangeText(key)}</p>
        )}
        <div className="app-form__row">
          <Field label="Getriebe">
            {(control) => (
              <Select
                {...control}
                value={form.transmission}
                onChange={(event) =>
                  set("transmission", event.target.value as CarForm["transmission"])
                }
              >
                <option value="">–</option>
                <option value="manual">{TRANSMISSION_LABEL.manual}</option>
                <option value="automatic">{TRANSMISSION_LABEL.automatic}</option>
              </Select>
            )}
          </Field>
          <Field label="Karosserie">
            {(control) => (
              <Select
                {...control}
                value={form.body}
                onChange={(event) => set("body", event.target.value as CarForm["body"])}
              >
                <option value="">–</option>
                {BODIES.map((body) => (
                  <option key={body} value={body}>
                    {BODY_LABEL[body]}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <UnitInput
            label="Kofferraum"
            unit="l"
            value={form.bootLiters}
            error={errors.bootLiters}
            onChange={(value) => set("bootLiters", value)}
          />
        </div>
      </Section>

      <Section title="PREIS & ERWERB">
        <Money
          label="Angebotspreis inkl. Extras"
          value={form.price}
          error={errors.price}
          onChange={(value) => set("price", value)}
        />
        <Segmented
          label="Erwerb"
          options={ACQUISITIONS.map((value) => ({ value, label: ACQUISITION_LABEL[value] }))}
          value={form.acquisition}
          onChange={(value) => set("acquisition", value)}
        />
        {form.acquisition === "standard" ? (
          <>
            <div role="note" className="text-small app-car-form__note">
              Standard aus den Vergleichsparametern: {standardSummary(settings)}.{" "}
              <button
                type="button"
                className="app-link-button"
                onClick={() => setForm((current) => standardAsOffer(current, settings))}
              >
                eigenes Angebot eintragen
              </button>
            </div>
            <Money
              label={`Restwert nach ${settings.holdingMonths} Monaten (optional)`}
              value={form.resaleValue}
              error={errors["acquisition.resaleValue"]}
              help={resaleHelp}
              onChange={(value) => setAcq("resaleValue", value, "acquisition.resaleValue")}
            />
          </>
        ) : (
          <div role="note" className="text-small app-car-form__note">
            Eigenes Angebot vom Händler. Standard wäre: {standardSummary(settings)}.
          </div>
        )}
        {form.acquisition === "cash" && (
          <Money
            label={`Restwert nach ${settings.holdingMonths} Monaten`}
            value={form.resaleValue}
            error={errors["acquisition.resaleValue"]}
            help={resaleHelp}
            onChange={(value) => setAcq("resaleValue", value, "acquisition.resaleValue")}
          />
        )}
        {form.acquisition === "financing" && (
          <div className="app-form__row">
            <Money
              label="Anzahlung"
              value={form.downPayment}
              error={errors["acquisition.downPayment"]}
              onChange={(value) => setAcq("downPayment", value, "acquisition.downPayment")}
            />
            <UnitInput
              label="Sollzins p. a."
              unit="%"
              value={form.interestRate}
              error={errors["acquisition.interestRate"]}
              onChange={(value) => setAcq("interestRate", value, "acquisition.interestRate")}
            />
            <UnitInput
              label="Laufzeit"
              unit="Monate"
              value={form.termMonths}
              error={errors["acquisition.termMonths"]}
              onChange={(value) => setAcq("termMonths", value, "acquisition.termMonths")}
            />
            <Money
              label="Schlussrate"
              value={form.balloon}
              error={errors["acquisition.balloon"]}
              help="0 = ohne Schlussrate"
              onChange={(value) => setAcq("balloon", value, "acquisition.balloon")}
            />
            {showOverride ? (
              <Money
                label="Rate laut Angebot"
                value={form.installmentOverride}
                error={errors["acquisition.installmentOverride"]}
                help={
                  <>
                    {details?.computedInstallment !== undefined &&
                      `berechnet: ${formatCents(cents(details.computedInstallment))} · `}
                    <button
                      type="button"
                      className="app-link-button"
                      onClick={() => {
                        setShowOverride(false);
                        setAcq("installmentOverride", "", "acquisition.installmentOverride");
                      }}
                    >
                      berechnete Rate verwenden
                    </button>
                  </>
                }
                onChange={(value) =>
                  setAcq("installmentOverride", value, "acquisition.installmentOverride")
                }
              />
            ) : (
              <div className="ff-field">
                <span className="ff-field__label">Monatliche Rate</span>
                <div className="app-car-form__computed">
                  <span className="ff-amount" data-testid="computed-installment">
                    {details?.computedInstallment !== undefined
                      ? formatCents(cents(details.computedInstallment))
                      : "–"}
                  </span>
                  <span className="text-small ff-muted">berechnet</span>
                </div>
                <button
                  type="button"
                  className="app-link-button"
                  onClick={() => {
                    setShowOverride(true);
                    setAcq(
                      "installmentOverride",
                      centsToInput(details?.computedInstallment),
                      "acquisition.installmentOverride",
                    );
                  }}
                >
                  Rate aus Angebot übernehmen
                </button>
              </div>
            )}
            <Money
              label={`Restwert nach ${settings.holdingMonths} Monaten`}
              value={form.resaleValue}
              error={errors["acquisition.resaleValue"]}
              help={resaleHelp}
              onChange={(value) => setAcq("resaleValue", value, "acquisition.resaleValue")}
            />
          </div>
        )}
        {form.acquisition === "leasing" && (
          <div className="app-form__row">
            <Money
              label="Sonderzahlung"
              value={form.specialPayment}
              error={errors["acquisition.specialPayment"]}
              onChange={(value) => setAcq("specialPayment", value, "acquisition.specialPayment")}
            />
            <Money
              label="Leasingrate"
              value={form.monthlyRate}
              error={errors["acquisition.monthlyRate"]}
              onChange={(value) => setAcq("monthlyRate", value, "acquisition.monthlyRate")}
            />
            <UnitInput
              label="Laufzeit"
              unit="Monate"
              value={form.leasingTerm}
              error={errors["acquisition.termMonths"]}
              onChange={(value) => setAcq("leasingTerm", value, "acquisition.termMonths")}
            />
            <UnitInput
              label="Freikilometer"
              unit="km/J"
              value={form.kmLimit}
              error={errors["acquisition.kmLimitPerYear"]}
              onChange={(value) => setAcq("kmLimit", value, "acquisition.kmLimitPerYear")}
            />
            <UnitInput
              label="Mehrkilometer"
              unit="€/km"
              value={form.excessKmPrice}
              error={errors["acquisition.excessKmPrice"]}
              onChange={(value) => setAcq("excessKmPrice", value, "acquisition.excessKmPrice")}
            />
            <Money
              label="Gebühren"
              value={form.fees}
              error={errors["acquisition.fees"]}
              help="Überführung, Zulassung, Rückgabe"
              onChange={(value) => setAcq("fees", value, "acquisition.fees")}
            />
          </div>
        )}
      </Section>

      <Section title="LAUFENDE KOSTEN PRO JAHR">
        <div className="app-form__row">
          <Money
            label="Versicherung"
            value={form.insurance}
            error={errors.insurancePerYear}
            onChange={(value) => set("insurance", value)}
          />
          <Money
            label="Kfz-Steuer"
            value={form.tax}
            error={errors.taxPerYear}
            onChange={(value) => set("tax", value)}
          />
          <Money
            label="Wartung & Reifen"
            value={form.maintenance}
            error={errors.maintenancePerYear}
            onChange={(value) => set("maintenance", value)}
          />
        </div>
        {form.costItems.map((item, index) => (
          <div key={index} className="app-car-form__item">
            <Input
              aria-label={`Name von Position ${index + 1}`}
              placeholder="z. B. Stellplatz"
              maxLength={40}
              value={item.name}
              aria-invalid={errors[`costItems[${index}].name`] ? true : undefined}
              onChange={(event) =>
                set(
                  "costItems",
                  form.costItems.map((it, i) =>
                    i === index ? { ...it, name: event.target.value } : it,
                  ),
                )
              }
            />
            <AmountInput
              aria-label={`${item.name || `Position ${index + 1}`} Euro pro Jahr`}
              value={item.amount}
              onChange={(event) =>
                set(
                  "costItems",
                  form.costItems.map((it, i) =>
                    i === index ? { ...it, amount: event.target.value } : it,
                  ),
                )
              }
            />
            <Button
              variant="ghost"
              aria-label={`${item.name || `Position ${index + 1}`} entfernen`}
              onClick={() =>
                set(
                  "costItems",
                  form.costItems.filter((_, i) => i !== index),
                )
              }
            >
              <Icon name="trash" />
            </Button>
          </div>
        ))}
        {(errors.costItems || form.costItems.some((_, i) => errors[`costItems[${i}].name`])) && (
          <p className="text-small app-car-form__error" role="alert">
            {errors.costItems ?? "Bitte jeder Position einen Namen geben."}
          </p>
        )}
        <Button
          variant="ghost"
          className="app-car-form__add"
          disabled={form.costItems.length >= MAX_COST_ITEMS}
          onClick={() => set("costItems", [...form.costItems, { name: "", amount: "" }])}
        >
          + Position hinzufügen
        </Button>
      </Section>

      <Section title="EIGENE FELDER">
        {fields.length > 0 && (
          <div className="app-form__row">
            {fields.map((field) =>
              field.kind === "number" ? (
                <UnitInput
                  key={field.id}
                  label={field.name}
                  unit={field.unit ?? ""}
                  value={form.custom[field.id] ?? ""}
                  error={errors[`custom.${field.id}`]}
                  onChange={(value) => set("custom", { ...form.custom, [field.id]: value })}
                />
              ) : (
                <Field key={field.id} label={field.name} error={errors[`custom.${field.id}`]}>
                  {(control) => (
                    <Input
                      {...control}
                      maxLength={100}
                      value={form.custom[field.id] ?? ""}
                      onChange={(event) =>
                        set("custom", { ...form.custom, [field.id]: event.target.value })
                      }
                    />
                  )}
                </Field>
              ),
            )}
          </div>
        )}
        <Button variant="ghost" className="app-car-form__add" onClick={onManageFields}>
          Felder verwalten ({fields.length} von {MAX_FIELDS})
        </Button>
      </Section>

      <Field label="Notiz" error={errors.note}>
        {(control) => (
          <textarea
            {...control}
            className="ff-input app-textarea"
            rows={2}
            maxLength={2000}
            value={form.note}
            onChange={(event) => set("note", event.target.value)}
          />
        )}
      </Field>

      <section aria-label="Vorschau" className="app-car-preview">
        <span className="text-label ff-muted">VORSCHAU</span>
        {key && details ? (
          <>
            <dl className="app-car-preview__grid">
              <dt>Vollkosten / Monat</dt>
              <dd className="amount-lg" data-testid="preview-full">
                {formatCents(cents(key.fullCostPerMonth))}
              </dd>
              <dt className="ff-muted">Monatlich vom Konto</dt>
              <dd className="ff-amount">{formatCents(cents(key.fromAccountPerMonth))}</dd>
              {details.oneOffs.map((oneOff) => (
                <div key={`${oneOff.kind}-${oneOff.month}`} className="app-car-preview__pair">
                  <dt className="ff-muted">{oneOffText(oneOff, key.months)}</dt>
                  <dd className="ff-amount">{formatCents(cents(oneOff.amount))}</dd>
                </div>
              ))}
            </dl>
            <BreakdownBar lines={details.breakdown} />
            {key.hints.map((hint) => (
              <p key={hint} className="text-small app-car-hint">
                {hint}
              </p>
            ))}
          </>
        ) : (
          <p className="text-small ff-muted app-hint">
            {preview.isError
              ? errorMessage(preview.error)
              : "Preis und Verbrauch eingeben, dann erscheinen hier die Kosten."}
          </p>
        )}
      </section>

      {message && (
        <div className="app-alert" role="alert">
          {message}
        </div>
      )}
      <div className="app-form__actions">
        <span className="app-form__actions-end">
          <Button
            type="submit"
            variant="primary"
            disabled={action.isPending}
            onClick={() => (next.current = false)}
          >
            Speichern
          </Button>
          {!car && (
            <Button type="submit" disabled={action.isPending} onClick={() => (next.current = true)}>
              Speichern & nächstes
            </Button>
          )}
        </span>
        <Button variant="ghost" onClick={() => onDone()}>
          Abbrechen
        </Button>
      </div>
    </form>
  );
}
