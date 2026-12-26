import { type ReactNode, useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type {
  Account,
  FinancingSummary,
  RepaymentComparison,
  RepaymentPlan,
  RepaymentScenario,
  RepaymentScenarioKind,
  RepaymentSettingsView,
} from "../../api/types";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  AmountInput,
  Button,
  Card,
  EmptyState,
  ErrorState,
  Field,
  Input,
  LoadingState,
  PageHeader,
  Select,
} from "../../components";
import { formatAmount, formatDate, todayIso } from "../../lib/format";
import { cents } from "../../lib/money";
import { useDebounced } from "../../lib/useDebounced";
import { MonthTable } from "./MonthTable";
import { WealthChart } from "./WealthChart";
import {
  useDeleteRepaymentPlan,
  useFinancings,
  useRepaymentComparison,
  useRepaymentPlans,
  useRepaymentSettings,
  useSaveRepaymentPlan,
  useSaveRepaymentSettings,
} from "./api";
import { isOneOff } from "./model";
import {
  type ChoiceForm,
  type Errors,
  SCENARIO_LABEL,
  SCENARIO_TEXT,
  type SettingsForm,
  choiceForm,
  financingEnd,
  mark,
  month,
  parseChoice,
  parseSettings,
  phaseRows,
  phaseTitle,
  settingsForm,
  verdict,
  warnings,
} from "./repaymentPlan";

const PARAM = "finanzierung";

/** Ways to pay off a financing, compared by the wealth at its end, and the saved plan (WP-57, ADR-0015). */
export function RepaymentPlanPage() {
  const [params, setParams] = useSearchParams();
  const financings = useFinancings();
  const plans = useRepaymentPlans();
  const settings = useRepaymentSettings();
  const accounts = useAccounts();
  const failed = [financings, plans, settings, accounts].find((q) => q.isError);

  let body: ReactNode;
  if (failed) {
    body = <ErrorState title="Nicht geladen">{errorMessage(failed.error)}</ErrorState>;
  } else if (!financings.data || !plans.data || !settings.data || !accounts.data) {
    body = <LoadingState />;
  } else {
    const running = financings.data.filter((f) => !f.paidOff && !isOneOff(f));
    const chosen = running.find((f) => String(f.id) === params.get(PARAM)) ?? running[0];
    body = chosen ? (
      <Planner
        key={chosen.id}
        financing={chosen}
        financings={running}
        onFinancing={(id) => setParams({ [PARAM]: id }, { replace: true })}
        plan={plans.data.find((p) => p.financingId === chosen.id)}
        view={settings.data}
        accounts={accounts.data.filter((a) => a.scope === "private" && !a.closedOn)}
      />
    ) : (
      <EmptyState title="Keine laufende Finanzierung mit Raten">
        Planen lässt sich nur eine Finanzierung, die noch läuft.
      </EmptyState>
    );
  }
  return (
    <>
      <Link className="text-small app-so-back" to={ROUTES.financings}>
        ‹ Finanzierungen
      </Link>
      <PageHeader
        title="Sondertilgung planen"
        context="Welcher Weg bringt am Ende das höchste Vermögen?"
      />
      {body}
    </>
  );
}

function Planner({
  financing,
  financings,
  onFinancing,
  plan,
  view,
  accounts,
}: {
  financing: FinancingSummary;
  financings: readonly FinancingSummary[];
  onFinancing: (id: string) => void;
  plan?: RepaymentPlan;
  view: RepaymentSettingsView;
  accounts: readonly Account[];
}) {
  const today = todayIso();
  const [assumptions, setAssumptions] = useState(() => settingsForm(view));
  const [choice, setChoice] = useState(() =>
    choiceForm(plan, view.suggestion.sourceAccountId, nextMonth(today)),
  );
  const [status, setStatus] = useState<string>();
  const [failure, setFailure] = useState<string>();
  const parsedSettings = parseSettings(assumptions);
  const parsedChoice = parseChoice(choice);
  const [open] = useState(parsedSettings.value === undefined);

  const input =
    parsedSettings.value && parsedChoice.value
      ? { settings: parsedSettings.value, choice: parsedChoice.value }
      : undefined;
  const debounced = useDebounced(input ? JSON.stringify(input) : undefined);
  const settled = input !== undefined && JSON.stringify(input) === debounced;
  const comparison = useRepaymentComparison(
    financing.id,
    input && debounced ? (JSON.parse(debounced) as typeof input) : undefined,
  );
  useRememberSettings(
    parsedSettings.value ? JSON.stringify(parsedSettings.value) : undefined,
    view,
  );

  const report = {
    onDone: (message: string) => {
      setFailure(undefined);
      setStatus(message);
    },
    onError: (message: string) => {
      setStatus(undefined);
      setFailure(message);
    },
  };
  const save = useSaveRepaymentPlan(financing.id, report);
  const remove = useDeleteRepaymentPlan(financing.id, report);
  const changed = () => {
    setStatus(undefined);
    setFailure(undefined);
  };
  const names = new Map(accounts.map((a) => [a.id, a.name]));
  const name = (id: number) => names.get(id) ?? "Konto";

  return (
    <div className="app-rp-page">
      <Card
        title="Was willst du tilgen?"
        meta={plan && <DeletePlan pending={remove.isPending} onDelete={() => remove.mutate()} />}
      >
        <ChoiceFields
          form={choice}
          errors={parsedChoice.errors}
          accounts={accounts}
          balloon={financing.balloon !== undefined}
          computedSavings={
            comparison.data?.scenarios.find((s) => s.kind === "save")?.savingsMonthly
          }
          onChange={(next) => {
            setChoice(next);
            changed();
          }}
        >
          <Field label="Finanzierung">
            {(control) => (
              <Select
                {...control}
                value={financing.id}
                onChange={(event) => onFinancing(event.target.value)}
              >
                {financings.map((f) => (
                  <option key={f.id} value={f.id}>
                    {f.name}
                  </option>
                ))}
              </Select>
            )}
          </Field>
        </ChoiceFields>
      </Card>
      <Card>
        <details className="app-rp-assumptions" open={open}>
          <summary className="ff-card__title">Annahmen</summary>
          <SettingsFields
            form={assumptions}
            errors={parsedSettings.errors}
            accounts={accounts}
            spendingHint={view.suggestion.spendingAccountId}
            onChange={(next) => {
              setAssumptions(next);
              changed();
            }}
          />
        </details>
      </Card>
      {status && (
        <p className="app-status" role="status">
          {status}
        </p>
      )}
      {failure && (
        <div className="app-alert" role="alert">
          {failure}
        </div>
      )}
      {!input ? (
        <p className="text-small ff-muted app-hint">
          Bitte die markierten Felder ausfüllen, dann erscheint der Vergleich.
        </p>
      ) : comparison.isError ? (
        <div className="app-alert" role="alert">
          {errorMessage(comparison.error)}
        </div>
      ) : comparison.data ? (
        <Scenarios
          result={comparison.data}
          name={name}
          main={input.settings.mainAccountId}
          financing={financing}
          saved={plan?.scenario}
          disabled={!settled || comparison.isPlaceholderData || save.isPending}
          onSave={(scenario) => save.mutate({ scenario, ...input })}
        />
      ) : (
        <LoadingState />
      )}
    </div>
  );
}

/** The 1st of next month: a day that is always in the future. */
function nextMonth(today: string): string {
  const [year, month] = today.split("-").map(Number) as [number, number];
  return month === 12 ? `${year + 1}-01-01` : `${year}-${String(month + 1).padStart(2, "0")}-01`;
}

/** Saves the assumptions a moment after they changed, so they are there next time. */
function useRememberSettings(settings: string | undefined, view: RepaymentSettingsView) {
  const { mutate } = useSaveRepaymentSettings();
  const last = useRef(view.settings && canonical(view.settings));
  const debounced = useDebounced(settings, 800);
  useEffect(() => {
    if (!debounced) return;
    const next = canonical(JSON.parse(debounced) as object);
    if (next === last.current) return;
    last.current = next;
    mutate(JSON.parse(debounced));
  }, [debounced, mutate]);
}

const canonical = (value: object) =>
  JSON.stringify(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)));

function DeletePlan({ pending, onDelete }: { pending: boolean; onDelete: () => void }) {
  const [confirm, setConfirm] = useState(false);
  return confirm ? (
    <Button variant="danger" disabled={pending} onClick={onDelete}>
      Plan wirklich löschen?
    </Button>
  ) : (
    <Button variant="ghost" onClick={() => setConfirm(true)}>
      Plan löschen
    </Button>
  );
}

type FieldsProps<T> = {
  form: T;
  errors: Errors<T>;
  accounts: readonly Account[];
  onChange: (form: T) => void;
};

/** Field builders for a form of plain texts. */
function fieldsFor<T extends Record<string, string>>({ form, errors, onChange }: FieldsProps<T>) {
  const bind = (field: keyof T & string) => ({
    value: form[field],
    onChange: (event: { target: { value: string } }) =>
      onChange({ ...form, [field]: event.target.value }),
  });
  return {
    amount: (field: keyof T & string, label: string, help?: string) => (
      <Field label={label} help={help} error={errors[field]}>
        {(control) => <AmountInput {...control} {...bind(field)} placeholder="0,00" />}
      </Field>
    ),
    percent: (field: keyof T & string, label: string, help?: string) => (
      <Field label={label} help={help} error={errors[field]}>
        {(control) => (
          <div className="ff-input-wrap">
            <Input {...control} {...bind(field)} inputMode="decimal" className="ff-input--amount" />
            <span className="ff-input-wrap__suffix" aria-hidden="true">
              %
            </span>
          </div>
        )}
      </Field>
    ),
    input: (field: keyof T & string, label: string, type: string, help?: string) => (
      <Field label={label} help={help} error={errors[field]}>
        {(control) => <Input {...control} {...bind(field)} type={type} />}
      </Field>
    ),
    account: (
      field: keyof T & string,
      label: string,
      options: readonly Account[],
      help?: string,
      none = "Bitte wählen",
    ) => (
      <Field label={label} help={help} error={errors[field]}>
        {(control) => (
          <Select {...control} {...bind(field)}>
            <option value="">{none}</option>
            {options.map((a) => (
              <option key={a.id} value={a.id}>
                {a.name}
              </option>
            ))}
          </Select>
        )}
      </Field>
    ),
  };
}

function ChoiceFields({
  balloon,
  computedSavings,
  children,
  ...props
}: FieldsProps<ChoiceForm> & {
  balloon: boolean;
  /** Of the scenario "save", shown while the field is empty. */
  computedSavings?: number;
  children: ReactNode;
}) {
  const f = fieldsFor(props);
  return (
    <div className="app-rp-inputs">
      {children}
      {f.amount("onceAmount", "Einmal tilgen", "leer = nicht vergleichen")}
      {f.input("onceDate", "Am", "date", "auch der Tag der jährlichen Tilgung")}
      {f.amount("yearlyAmount", "Zusätzlich pro Jahr", "leer = nicht vergleichen")}
      {f.account("sourceAccountId", "Geld kommt von", props.accounts)}
      {balloon &&
        f.amount(
          "savingsMonthly",
          "Ansparen pro Monat",
          computedSavings === undefined || props.form.savingsMonthly.trim()
            ? "leer = automatisch berechnet"
            : `automatisch: ${formatAmount(cents(computedSavings))} für „Ansparen“`,
        )}
    </div>
  );
}

function SettingsFields({
  spendingHint,
  ...props
}: FieldsProps<SettingsForm> & { spendingHint?: number }) {
  const hint = props.accounts.find((a) => a.id === spendingHint)?.name;
  const f = fieldsFor(props);
  const depots = props.accounts.filter((a) => a.kind === "brokerage");
  const others = props.accounts.filter((a) => a.kind !== "brokerage");
  return (
    <>
      <div className="app-rp-inputs">
        {f.account("mainAccountId", "Zahlkonto", others, "von hier gehen die Überträge ab")}
        {f.amount("livingCosts", "Pauschale pro Monat", "Lebensmittel, Shopping und so weiter")}
        {f.account(
          "spendingAccountId",
          "Konto zum Ausgeben",
          others,
          `Überträge dorthin zählen als ausgegeben${hint ? `, z. B. ${hint}` : ""}`,
          "Keins",
        )}
        {f.amount(
          "monthlyAmount",
          "Zurücklegen pro Monat",
          "ersetzt den Dauerauftrag aufs Sparkonto",
        )}
        {f.account("reserveAccountId", "Notgroschen-Konto", others)}
        {f.amount("reserveTarget", "Ziel Notgroschen", "wird zuerst gefüllt, nie angetastet")}
        {f.account(
          "savingsAccountId",
          "Tagesgeld-Konto",
          others,
          "darf das Notgroschen-Konto sein",
        )}
        {f.account("depotAccountId", "Depot für den Rest", depots)}
        {f.amount(
          "savingsShare",
          "Davon aufs Tagesgeld",
          "wenn du nicht für die Schlussrate sparst",
        )}
        {f.account(
          "firstAccountId",
          "Einmalig zuerst auf",
          others,
          "z. B. jährliche Kosten",
          "Nein",
        )}
        {props.form.firstAccountId && f.input("firstMonth", "Im Monat", "month")}
      </div>
      <div className="app-rp-inputs">
        {f.percent("returnRate", "Rendite der Depots p. a.")}
        {f.percent("gainsTax", "Steuer auf Gewinne", "Aktienfonds meist 18,5 %")}
        {f.percent("savingsRate", "Tagesgeldzins p. a.")}
        {f.percent("fee", "Gebühr für Sondertilgung", "steht im Kreditvertrag")}
        {f.percent("loanRate", "Zins neuer Kredit p. a.")}
        {f.input("loanMonths", "Laufzeit neuer Kredit", "text", "in Monaten")}
      </div>
    </>
  );
}

/** Wealth and debts, which can be negative: `money` leaves the sign out. */
const signed = (value: number) => <Amount value={cents(value)} />;
const money = (value: number) => <Amount value={cents(value)} kind="transfer" />;

type Figure = { label: string; value: (s: RepaymentScenario) => ReactNode; strong?: boolean };

/** The rows of the comparison; those that are 0 everywhere are left out. */
function figures(scenarios: readonly RepaymentScenario[], end: number | undefined): Figure[] {
  const any = (pick: (s: RepaymentScenario) => number) => scenarios.some((s) => pick(s) !== 0);
  const row = (label: string, pick: (s: RepaymentScenario) => number): Figure[] =>
    any(pick) ? [{ label, value: (s) => (pick(s) === 0 ? "–" : money(pick(s))) }] : [];
  return [
    ...(end === undefined
      ? []
      : [
          {
            label: `Vermögen ${month(scenarios[0]!.course[end]!.date)}`,
            value: (s: RepaymentScenario) => signed(s.course[end]!.wealth),
          },
        ]),
    {
      label: `Vermögen ${month(scenarios[0]!.course.at(-1)!.date)}`,
      value: (s) => signed(s.wealth),
      strong: true,
    },
    {
      label: "Unterschied zum besten",
      value: (s) =>
        s.differenceToBest === 0 ? "–" : <Amount value={cents(s.differenceToBest)} plus />,
    },
    ...row("Ansparen pro Monat", (s) => s.savingsMonthly),
    ...row("Schlussrate", (s) => s.finalPayment),
    ...row("Neuer Kredit", (s) => s.newLoan),
    ...row("Rate des neuen Kredits", (s) => s.newLoanInstallment),
    ...row("Zinsen des neuen Kredits", (s) => s.newLoanInterest),
    ...row("Zinsen ab heute", (s) => s.interest),
    ...row("Gebühren", (s) => s.fees),
    ...row("Steuer durch Verkäufe", (s) => s.saleTax),
    { label: "Abbezahlt am", value: (s) => formatDate(s.payoffDate) },
  ];
}

function Scenarios({
  result,
  name,
  main,
  financing,
  saved,
  disabled,
  onSave,
}: {
  result: RepaymentComparison;
  name: (id: number) => string;
  main: number;
  financing: FinancingSummary;
  saved?: RepaymentScenarioKind;
  disabled: boolean;
  onSave: (scenario: RepaymentScenarioKind) => void;
}) {
  const end = financingEnd(result.scenarios, financing.balloon?.dueDate);
  const rows = figures(result.scenarios, end);
  const best = (s: RepaymentScenario) => mark(s, result.scenarios) !== undefined;
  const summary = verdict(result.scenarios);
  const ordered = [...result.scenarios].sort((a, b) => b.wealth - a.wealth);
  return (
    <>
      <Today result={result} main={name(main)} />
      {end !== undefined && (
        <p className="app-hint">
          {financing.name} endet im {month(financing.balloon!.dueDate)}. Verglichen wird bis{" "}
          {month(result.horizon)}, weil erst dann der neue Kredit für die Schlussrate abbezahlt
          wäre. Die Laufzeit steht in den Annahmen.
        </p>
      )}
      {summary && <p className="text-body-strong app-rp-verdict">{summary}</p>}
      <Card
        title="Szenarien"
        meta={`Stand ${formatDate(result.horizon)}`}
        className="app-only-wide"
      >
        <div className="ff-table-wrap">
          <table className="ff-table app-rp-table" aria-label="Szenarien">
            <thead>
              <tr>
                <th>
                  <span className="app-visually-hidden">Kennzahl</span>
                </th>
                {result.scenarios.map((s) => (
                  <th key={s.kind} className={best(s) ? "num app-rp-best" : "num"}>
                    {best(s) && <span className="ff-tag">{mark(s, result.scenarios)}</span>}
                    {SCENARIO_LABEL[s.kind]}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.label} className={row.strong ? "app-rp-wealth" : undefined}>
                  <td>{row.label}</td>
                  {result.scenarios.map((s) => (
                    <td key={s.kind} className={best(s) ? "num app-rp-best" : "num"}>
                      {row.value(s)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>
      {result.scenarios.length > 1 && (
        <Card title={`Unterschied zu „${SCENARIO_LABEL[result.scenarios[0]!.kind]}“`}>
          <WealthChart scenarios={result.scenarios} end={end} />
          {end !== undefined && (
            <p className="text-small ff-muted app-hint">
              Gestrichelt: {financing.name} ist zu Ende, ab hier läuft der neue Kredit.
            </p>
          )}
        </Card>
      )}
      <MonthTable result={result} financing={financing} name={name} end={end} />
      <div className="app-rp-cards">
        {ordered.map((s) => (
          <article
            key={s.kind}
            className={best(s) ? "ff-card app-rp-card app-rp-card--best" : "ff-card app-rp-card"}
            aria-label={SCENARIO_LABEL[s.kind]}
          >
            <div className="ff-card__head">
              <h2 className="ff-card__title">{SCENARIO_LABEL[s.kind]}</h2>
              {best(s) && <span className="ff-tag">{mark(s, result.scenarios)}</span>}
            </div>
            <p className="text-small ff-muted">{SCENARIO_TEXT[s.kind]}</p>
            <dl className="app-rp-list text-small app-only-narrow">
              {rows.map((row) => (
                <Row key={row.label} label={row.label} strong={row.strong}>
                  {row.value(s)}
                </Row>
              ))}
            </dl>
            <Warnings items={warnings(s, name, main)} />
            <Transfers scenario={s} today={result.transfersToday} name={name} main={main} />
            <ExtraPayments scenario={s} payer={financing.account.name} />
            <div className="app-rp-card__action">
              {s.kind === saved && <p className="text-small text-body-strong">Dein Plan</p>}
              <Button
                variant={s.kind === result.best ? "primary" : "secondary"}
                disabled={disabled}
                onClick={() => onSave(s.kind)}
              >
                {s.kind === saved ? "Änderungen speichern" : "Als Plan speichern"}
              </Button>
            </div>
          </article>
        ))}
      </div>
      <p className="text-small ff-muted app-hint">
        Vermögen = alle privaten Konten und Depots nach Steuern, minus Restschulden.{" "}
        {end !== undefined &&
          "Wer keinen neuen Kredit braucht oder weniger zahlt, legt die gesparte Rate so lange ins Depot. "}
        Gerechnet mit gleichbleibender Rendite und deinen Daueraufträgen. Eine Rechnung, keine
        Anlageberatung.
      </p>
      <p className="text-small ff-muted app-hint">
        Ein gespeicherter Plan trägt nur die Sondertilgungen ein, ohne Gebühr. Daueraufträge stellst
        du selbst um.
      </p>
    </>
  );
}

/** What today's wealth is made of, and what is left on the main account per month. */
function Today({ result, main }: { result: RepaymentComparison; main: string }) {
  const { assets, debts, wealth } = result.today;
  return (
    <Card title="Stand heute">
      <dl className="app-rp-list app-rp-today" aria-label="Stand heute">
        <Row label="Konten und Depots">{signed(assets)}</Row>
        {debts.map((debt) => (
          <Row key={debt.financingId} label={`Schulden ${debt.name}`}>
            {signed(-debt.remaining)}
          </Row>
        ))}
        <Row label="Vermögen heute" strong>
          {signed(wealth)}
        </Row>
      </dl>
      <p className="text-small ff-muted app-hint">
        Was du mit den Krediten gekauft hast, zählt nicht mit, zum Beispiel ein Auto. Deshalb kann
        hier ein Minus stehen.
      </p>
      {result.mainMonthly !== undefined && (
        <p className="app-hint">
          {result.mainMonthly < 0 ? "Pro Monat fehlen auf " : "Pro Monat bleiben auf "}
          {main} im Schnitt <strong>{money(Math.abs(result.mainMonthly))}</strong>
          {result.mainMonthly < 0 ? "." : " übrig."}{" "}
          <span className="text-small ff-muted">
            Nach allen Daueraufträgen, Raten, Überträgen und der Pauschale, in den nächsten 12
            Monaten.
          </span>
        </p>
      )}
    </Card>
  );
}

function Row({
  label,
  strong,
  children,
}: {
  label: string;
  strong?: boolean;
  children: ReactNode;
}) {
  return (
    <>
      <dt className={strong ? "text-body-strong" : "ff-muted"}>{label}</dt>
      <dd className={strong ? "text-body-strong" : undefined}>{children}</dd>
    </>
  );
}

function Warnings({ items }: { items: readonly string[] }) {
  if (items.length === 0) return null;
  return (
    <ul className="app-rp-warnings text-small" aria-label="Hinweise">
      {items.map((text) => (
        <li key={text}>{text}</li>
      ))}
    </ul>
  );
}

function Transfers({
  scenario,
  today,
  name,
  main,
}: {
  scenario: RepaymentScenario;
  today: RepaymentComparison["transfersToday"];
  name: (id: number) => string;
  main: number;
}) {
  if (scenario.phases.length === 0) return null;
  return (
    <section>
      <h3 className="text-body-strong">Überträge pro Monat von {name(main)}</h3>
      {scenario.phases.map((phase) => (
        <dl key={phase.from} className="app-rp-list text-small" aria-label={phaseTitle(phase)}>
          <Row label={phaseTitle(phase)} strong>
            {money(phase.transfers.reduce((sum, t) => sum + t.amount, 0))}
          </Row>
          {phaseRows(phase.transfers, today).map((row) => (
            <Row key={row.accountId} label={name(row.accountId)}>
              {money(row.amount)}
              {row.amount !== row.today && (
                <span className="ff-muted"> (heute {money(row.today)})</span>
              )}
            </Row>
          ))}
        </dl>
      ))}
    </section>
  );
}

function ExtraPayments({ scenario, payer }: { scenario: RepaymentScenario; payer: string }) {
  if (scenario.extraPayments.length === 0) return null;
  return (
    <section>
      <h3 className="text-body-strong">Sondertilgungen</h3>
      <dl className="app-rp-list text-small">
        {scenario.extraPayments.map((e) => (
          <Row key={e.date} label={formatDate(e.date)}>
            {money(e.amount)}
            {e.fee > 0 && <span className="ff-muted"> + {money(e.fee)} Gebühr</span>}
          </Row>
        ))}
      </dl>
      <p className="text-small ff-muted">Vorher das Geld auf {payer} übertragen.</p>
    </section>
  );
}
