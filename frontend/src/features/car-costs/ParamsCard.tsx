import { useEffect, useRef, useState } from "react";
import { ApiError, errorMessage } from "../../api/errors";
import { Field, Input, Segmented } from "../../components";
import { useDebounced } from "../../lib/useDebounced";
import { useSaveSettings } from "./api";
import {
  type CarErrors,
  type CarSettings,
  type SettingsForm,
  sameSettings,
  settingsForm,
  settingsSummary,
  standardSummary,
  toSettings,
} from "./model";

type Props = { settings: CarSettings; defaultOpen: boolean };

/**
 * "Vergleichsparameter" (WP-47): usage, prices and the standard purchase for all cars, saved on change (debounced);
 * the list recalculates after each save. Collapsed it shows a one-line summary.
 */
export function ParamsCard({ settings, defaultOpen }: Props) {
  const [form, setForm] = useState<SettingsForm>(() => settingsForm(settings));
  const [serverErrors, setServerErrors] = useState<CarErrors>({});
  const [saved, setSaved] = useState<string>();
  const { mutate, isPending } = useSaveSettings();
  const debounced = useDebounced(form, 600);
  const last = useRef(settings);
  const errors: CarErrors = { ...serverErrors, ...toSettings(form).errors };

  useEffect(() => {
    const parsed = toSettings(debounced);
    if (!parsed.settings || sameSettings(parsed.settings, last.current)) return;
    mutate(parsed.settings, {
      onSuccess: (stored) => {
        last.current = stored;
        setServerErrors({});
        setSaved("Gespeichert, die Liste ist neu berechnet.");
      },
      onError: (failure) => {
        setSaved(undefined);
        setServerErrors(
          failure instanceof ApiError
            ? { ...failure.fieldErrors(), form: failure.message }
            : { form: errorMessage(failure) },
        );
      },
    });
  }, [debounced, mutate]);

  const set = (patch: Partial<SettingsForm>) => {
    setSaved(undefined);
    setServerErrors({});
    setForm((current) => ({ ...current, ...patch }));
  };
  const text = (
    key: keyof SettingsForm,
    label: string,
    unit: string,
    error: string,
    help?: string,
  ) => (
    <Field label={label} error={errors[error]} help={help}>
      {(control) => (
        <div className="ff-input-wrap">
          <Input
            {...control}
            inputMode="decimal"
            autoComplete="off"
            className="ff-input--amount"
            style={{ paddingRight: `calc(${unit.length}ch + 20px)` }}
            value={form[key]}
            onChange={(event) => set({ [key]: event.target.value })}
          />
          <span className="ff-input-wrap__suffix" aria-hidden="true">
            {unit}
          </span>
        </div>
      )}
    </Field>
  );
  const financing = form.defaultAcquisition === "financing";

  return (
    <details className="ff-card app-car-params" open={defaultOpen}>
      <summary className="app-car-params__summary">
        <span className="ff-card__title">Vergleichsparameter</span>
        <span className="text-small ff-muted">
          {settingsSummary(settings)} · Standard: {standardSummary(settings)}
        </span>
      </summary>
      <div className="app-car-params__body">
        <div>
          <div className="text-label ff-muted">NUTZUNG &amp; PREISE</div>
          <div className="app-car-params__grid">
            {text("kmPerYear", "Fahrleistung", "km/J", "kmPerYear")}
            {text(
              "holdingMonths",
              "Haltedauer",
              "Monate",
              "holdingMonths",
              "Leasing: eigene Laufzeit",
            )}
            {text("fuelPrice", "Kraftstoff", "€/l", "fuelPrice")}
            {text("electricityPrice", "Strom (Mischpreis)", "€/kWh", "electricityPrice")}
            {text(
              "opportunityRate",
              "Alternativzins",
              "% p.a.",
              "opportunityRate",
              "0 = nicht einrechnen",
            )}
          </div>
        </div>
        <div>
          <div className="text-label ff-muted">
            STANDARD-ERWERB · gilt für jedes Auto ohne eigenes Angebot
          </div>
          <div className="app-car-params__grid">
            <div className="ff-field">
              <span className="ff-field__label">Art</span>
              <Segmented
                label="Standard-Erwerb"
                options={[
                  { value: "cash", label: "Bar" },
                  { value: "financing", label: "Finanzierung" },
                ]}
                value={form.defaultAcquisition}
                onChange={(value) => set({ defaultAcquisition: value })}
              />
            </div>
            {financing && (
              <>
                {text("downPayment", "Anzahlung", "% v. Preis", "defaultDownPaymentPermille")}
                {text("interestRate", "Sollzins", "%", "defaultInterestRate")}
                {text("termMonths", "Laufzeit", "Monate", "defaultTermMonths")}
                {text("balloon", "Schlussrate", "% v. Preis", "defaultBalloonPermille")}
              </>
            )}
            {text(
              "resale",
              `Restwert nach ${settings.holdingMonths} M`,
              "% v. Preis",
              "defaultResalePermille",
              "pro Auto überschreibbar",
            )}
          </div>
        </div>
        <p className="text-small ff-muted app-car-params__status" role="status">
          {errors.form ?? (isPending ? "Speichert …" : saved)}
        </p>
      </div>
    </details>
  );
}
