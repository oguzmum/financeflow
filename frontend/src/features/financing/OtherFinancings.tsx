import type { Account, FinancingSummary } from "../../api/types";
import { Card, Field, Select } from "../../components";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import type { FundingForm } from "./activePlan";
import { isOneOff } from "./model";

/** Everything else in the plan: where the money for payments in one sum comes from; the rest just keeps running. */
export function OtherFinancings({
  financings,
  form,
  errors,
  accounts,
  main,
  savings,
  onChange,
}: {
  financings: readonly FinancingSummary[];
  form: FundingForm;
  errors: Record<string, string>;
  accounts: readonly Account[];
  /** Ids as form texts. */
  main: string;
  savings: string;
  onChange: (form: FundingForm) => void;
}) {
  if (financings.length === 0) return null;
  const standard = accounts.find((a) => String(a.id) === savings)?.name;
  return (
    <Card title="Deine anderen Finanzierungen">
      <ul className="app-rp-others">
        {financings.map((f) => {
          const funding = form[f.id];
          const due = f.balloon;
          const set = (patch: Partial<NonNullable<typeof funding>>) =>
            funding && onChange({ ...form, [f.id]: { ...funding, ...patch } });
          return (
            <li key={f.id} aria-label={f.name}>
              <p className="app-hint">
                <span className="text-body-strong">{f.name}</span>
                <span className="text-small ff-muted">
                  {" "}
                  {funding && due
                    ? `${formatAmount(cents(due.payment))} ${isOneOff(f) ? "" : "Schlussrate "}am ${formatDate(due.dueDate)}`
                    : `läuft mit ${formatAmount(cents(f.installment))} im Monat weiter bis ${formatDate(f.payoffDate)}`}
                </span>
              </p>
              {funding && (
                <div className="app-rp-inputs">
                  <Field label={`Geld für ${f.name}`}>
                    {(control) => (
                      <Select
                        {...control}
                        value={funding.kind}
                        onChange={(event) =>
                          set({ kind: event.target.value as "save" | "existing", accountId: "" })
                        }
                      >
                        <option value="save">Monatlich ansparen</option>
                        <option value="existing">Aus vorhandenem Geld</option>
                      </Select>
                    )}
                  </Field>
                  <Field
                    label={funding.kind === "save" ? "Ansparen auf" : "Bezahlt von"}
                    error={errors[f.id]}
                    help={
                      funding.kind === "save"
                        ? "ein eigenes Unterkonto geht, muss aber nicht sein"
                        : undefined
                    }
                  >
                    {(control) => (
                      <Select
                        {...control}
                        value={funding.accountId}
                        onChange={(event) => set({ accountId: event.target.value })}
                      >
                        <option value="">
                          {funding.kind === "save"
                            ? `Wie sonst auch${standard ? ` (${standard})` : ""}`
                            : "Bitte wählen"}
                        </option>
                        {accounts
                          .filter(
                            (a) =>
                              String(a.id) !== main &&
                              !a.annualCostsReserve &&
                              (funding.kind === "existing" || a.kind !== "brokerage"),
                          )
                          .map((a) => (
                            <option key={a.id} value={a.id}>
                              {a.name}
                            </option>
                          ))}
                      </Select>
                    )}
                  </Field>
                </div>
              )}
            </li>
          );
        })}
      </ul>
    </Card>
  );
}
