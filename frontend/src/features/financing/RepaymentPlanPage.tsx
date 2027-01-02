import { type ReactNode, useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type {
  Account,
  ActiveRepaymentPlan,
  FinancingSummary,
  RepaymentComparison,
  RepaymentPlan,
  RepaymentScenario,
  RepaymentScenarioKind,
  RepaymentSettings,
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
import { ActivateSheet } from "./ActivateSheet";
import { MonthTransfersCard } from "./MonthTransfers";
import { OtherFinancings } from "./OtherFinancings";
import { budgetText, fundingForm, parseFundings } from "./activePlan";
import { SavingsTable } from "./SavingsTable";
import { WealthChart } from "./WealthChart";
import {
  useActiveRepaymentPlan,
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
  moneyAt,
  month,
  parseChoice,
  parseSettings,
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
  const active = useActiveRepaymentPlan();
  const failed = [financings, plans, settings, accounts, active].find((q) => q.isError);

  let body: ReactNode;
  if (failed) {
    body = <ErrorState title="Nicht geladen">{errorMessage(failed.error)}</ErrorState>;
  } else if (!financings.data || !plans.data || !settings.data || !accounts.data || !active.data) {
    body = <LoadingState />;
  } else {
    const running = financings.data.filter((f) => !f.paidOff && !isOneOff(f));
    const leading = active.data.active?.plan.financingId;
    const chosen =
      running.find((f) => String(f.id) === params.get(PARAM)) ??
      running.find((f) => f.id === leading) ??
      running.find((f) => f.balloon) ??
      running[0];
    body = chosen ? (
      <Planner
        key={chosen.id}
        financing={chosen}
        financings={running}
        others={financings.data.filter((f) => !f.paidOff && f.id !== chosen.id)}
        active={active.data.active}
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
        title="Mein Tilgungsplan"
        context="Ein Plan für alle Finanzierungen. Das aktive Szenario gilt überall in der App."
      />
      {body}
    </>
  );
}

function Planner({
  financing,
  financings,
  others,
  active,
  onFinancing,
  plan,
  view,
  accounts,
}: {
  financing: FinancingSummary;
  /** Those with scenarios to choose from. */
  financings: readonly FinancingSummary[];
  /** Everything else that still has to be paid. */
  others: readonly FinancingSummary[];
  /** The plan in force; it may lead with another financing. */
  active?: ActiveRepaymentPlan;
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
  const [fundings, setFundings] = useState(() =>
    fundingForm(
      others.filter((f) => f.balloon || isOneOff(f)),
      view.fundings,
    ),
  );
  const [activating, setActivating] = useState<RepaymentScenarioKind>();
  const parsedFundings = parseFundings(fundings);
  const parsedSettings = parseSettings(assumptions);
  const parsedChoice = parseChoice(choice);
  const [open] = useState(parsedSettings.value === undefined);

  const input =
    parsedSettings.value && parsedChoice.value && parsedFundings.value
      ? {
          settings: parsedSettings.value,
          choice: parsedChoice.value,
          fundings: parsedFundings.value,
        }
      : undefined;
  // with a plan in force, trying something out must not change it
  const stored = plan && view.settings && { view, plan };
  const trying =
    stored !== undefined &&
    input !== undefined &&
    JSON.stringify([canonical(input.settings), canonical(input.choice), canonical(fundings)]) !==
      JSON.stringify([
        canonical(parseSettings(settingsForm(view)).value ?? {}),
        canonical(
          parseChoice(choiceForm(plan, view.suggestion.sourceAccountId, nextMonth(today))).value ??
            {},
        ),
        canonical(
          fundingForm(
            others.filter((f) => f.balloon || isOneOff(f)),
            view.fundings,
          ),
        ),
      ]);
  const debounced = useDebounced(input ? JSON.stringify(input) : undefined);
  const settled = input !== undefined && JSON.stringify(input) === debounced;
  const comparison = useRepaymentComparison(
    financing.id,
    input && debounced ? (JSON.parse(debounced) as typeof input) : undefined,
  );
  useRememberSettings(
    parsedSettings.value && !active ? JSON.stringify(parsedSettings.value) : undefined,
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
  const save = useSaveRepaymentPlan(financing.id, {
    onDone: (message) => {
      setActivating(undefined);
      report.onDone(message);
    },
    onError: (message) => {
      setActivating(undefined);
      report.onError(message);
    },
  });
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
      <OtherFinancings
        financings={others}
        form={fundings}
        errors={parsedFundings.errors}
        accounts={accounts}
        main={assumptions.mainAccountId}
        savings={assumptions.savingsAccountId}
        onChange={(next) => {
          setFundings(next);
          changed();
        }}
      />
      <Card>
        <details className="app-rp-assumptions" open={open}>
          <summary className="ff-card__title">
            Annahmen für alle Finanzierungen
            {parsedSettings.value && (
              <span className="text-small ff-muted"> · {budgetText(parsedSettings.value)}</span>
            )}
          </summary>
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
      {trying && (
        <p className="app-status" role="note">
          Du probierst gerade etwas aus. Überall sonst gilt weiter dein aktiver Plan, bis du hier
          ein Szenario aktivierst.
        </p>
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
          settings={input.settings}
          source={input.choice.sourceAccountId}
          accounts={accounts}
          financing={financing}
          saved={plan?.scenario}
          disabled={!settled || comparison.isPlaceholderData || save.isPending}
          trying={trying}
          onActivate={setActivating}
        />
      ) : (
        <LoadingState />
      )}
      <ActivateSheet
        scenario={comparison.data?.scenarios.find((s) => s.kind === activating)}
        active={active}
        financing={financing}
        pending={save.isPending || !settled}
        onConfirm={() => activating && input && save.mutate({ scenario: activating, ...input })}
        onClose={() => setActivating(undefined)}
      />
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
            : `automatisch: höchstens ${formatAmount(cents(computedSavings))} für „Ansparen“`,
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
          "leer = alles, was im Monat übrig bleibt",
        )}
        {!props.form.monthlyAmount.trim() &&
          f.amount("buffer", "Soll am Monatsende übrig bleiben", "Puffer auf dem Zahlkonto")}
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

/** Wealth, which can be negative: `money` leaves the sign out. */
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
            value: (s: RepaymentScenario) => signed(moneyAt(s.course[end]!)),
          },
        ]),
    {
      label: `Vermögen ${month(scenarios[0]!.course.at(-1)!.date)}, nach Steuern`,
      value: (s) => signed(s.wealth),
      strong: true,
    },
    {
      label: "Unterschied zum besten",
      value: (s) =>
        s.differenceToBest === 0 ? "–" : <Amount value={cents(s.differenceToBest)} plus />,
    },
    ...row("Für die Finanzierung zurücklegen, höchstens pro Monat", (s) => s.savingsMonthly),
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
  settings,
  source,
  accounts,
  financing,
  saved,
  disabled,
  trying,
  onActivate,
}: {
  result: RepaymentComparison;
  name: (id: number) => string;
  settings: RepaymentSettings;
  source?: number;
  accounts: readonly Account[];
  financing: FinancingSummary;
  saved?: RepaymentScenarioKind;
  disabled: boolean;
  /** The figures differ from the plan in force. */
  trying: boolean;
  onActivate: (scenario: RepaymentScenarioKind) => void;
}) {
  const main = settings.mainAccountId;
  const end = financingEnd(result.scenarios, financing.balloon?.dueDate);
  const rows = figures(result.scenarios, end);
  const best = (s: RepaymentScenario) => mark(s, result.scenarios) !== undefined;
  const summary = verdict(result.scenarios);
  const ordered = [...result.scenarios].sort((a, b) => b.wealth - a.wealth);
  return (
    <>
      <Today result={result} />
      {end !== undefined && (
        <p className="app-hint">
          {financing.name} endet im {month(financing.balloon!.dueDate)}. Verglichen wird bis{" "}
          {month(result.horizon)}, weil erst dann der neue Kredit für die Schlussrate abbezahlt
          wäre. Die Laufzeit steht in den Annahmen.
        </p>
      )}
      {summary && <p className="text-body-strong app-rp-verdict">{summary}</p>}
      <MonthTransfersCard
        result={result}
        financing={financing}
        settings={settings}
        source={source}
        accounts={accounts}
        name={name}
        end={end}
        initial={saved ?? result.best}
      />
      <SavingsTable
        result={result}
        financing={financing}
        settings={settings}
        accounts={accounts}
        name={name}
        end={end}
        initial={saved ?? result.best}
      />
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
        <Card title="So entwickelt sich dein Vermögen">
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
            <ExtraPayments scenario={s} payer={financing.account.name} />
            <div className="app-rp-card__action">
              {s.kind === saved && (
                <p className="text-small text-body-strong">
                  Aktiv{trying ? ", mit anderen Werten als hier" : ", gilt überall"}
                </p>
              )}
              {(s.kind !== saved || trying) && (
                <Button
                  variant={s.kind === result.best ? "primary" : "secondary"}
                  disabled={disabled}
                  onClick={() => onActivate(s.kind)}
                >
                  {s.kind === saved ? "Änderungen übernehmen" : "Aktivieren"}
                </Button>
              )}
            </div>
          </article>
        ))}
      </div>
      <p className="text-small ff-muted app-hint">
        Vermögen = alle privaten Konten und Depots. Am Ende sind Steuern auf Gewinne und Kredite,
        die dann noch laufen, abgezogen.{" "}
        {end !== undefined &&
          "Wer keinen neuen Kredit braucht oder weniger zahlt, legt die gesparte Rate so lange ins Depot. "}
        Gerechnet mit gleichbleibender Rendite und deinen Daueraufträgen. Eine Rechnung, keine
        Anlageberatung.
      </p>
      <p className="text-small ff-muted app-hint">
        Das aktive Szenario trägt die Sondertilgungen ein, ohne Gebühr. Daueraufträge stellst du
        selbst um.
      </p>
    </>
  );
}

/** Where every scenario starts. */
function Today({ result }: { result: RepaymentComparison }) {
  return (
    <Card title="Dein Vermögen heute">
      <p className="ff-stat app-rp-today">{signed(moneyAt(result.scenarios[0]!.course[0]!))}</p>
      <p className="text-small ff-muted app-hint">
        Alle privaten Konten und Depots. Schulden und Autowert zählen nicht mit.
      </p>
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
