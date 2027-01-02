/** The repayment plan in force (WP-59, ADR-0015 §4), worded per financing. The amounts come from the server. */
import type {
  ActiveRepaymentPlan,
  FinancingSummary,
  RepaymentFunding,
  RepaymentScenario,
  RepaymentSettings,
} from "../../api/types";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { SCENARIO_LABEL, month, phaseTitle } from "./repaymentPlan";

const euro = (value: number) => formatAmount(cents(value));

/** What decides every monthly amount, readable without opening the assumptions. */
export function budgetText(settings: RepaymentSettings): string {
  return settings.monthlyAmount === undefined
    ? `am Monatsende bleiben ${euro(settings.buffer ?? 0)} übrig`
    : `fest ${euro(settings.monthlyAmount)} im Monat zurücklegen`;
}

/** A stretch of months with the same amount. */
export type SavingStep = { from: string; to: string; amount: number };

/** What is put aside for one financing, month by month; months without anything are left out. */
export function savingSteps(s: RepaymentScenario, financingId: number): SavingStep[] {
  const steps: SavingStep[] = [];
  let open = false;
  for (const m of s.months) {
    const amount = m.pots
      .filter((p) => p.financingId === financingId)
      .reduce((sum, p) => sum + p.amount, 0);
    const last = steps.at(-1);
    if (amount > 0 && open && last?.amount === amount) last.to = m.month;
    else if (amount > 0) steps.push({ from: m.month, to: m.month, amount });
    open = amount > 0;
  }
  return steps;
}

function monthCount({ from, to }: SavingStep): number {
  const index = (iso: string) => Number(iso.slice(0, 4)) * 12 + Number(iso.slice(5, 7));
  return index(to) - index(from) + 1;
}

export const stepText = (step: SavingStep) => `${phaseTitle(step)}: ${euro(step.amount)} im Monat`;

/** One line per financing for its row, e.g. "Ansparen · ab April 2027: 219,00 € im Monat". */
export function planLine(
  active: ActiveRepaymentPlan,
  financing: FinancingSummary,
  name: (id: number) => string,
): string {
  const { plan, scenario } = active;
  // the first month often gets only what was left over, so name the amount that lasts longest
  const main = savingSteps(scenario, financing.id).reduce<SavingStep | undefined>(
    (longest, step) => (longest && monthCount(longest) >= monthCount(step) ? longest : step),
    undefined,
  );
  const saving = main && `ab ${month(main.from)}: ${euro(main.amount)} im Monat`;
  if (financing.id === plan.financingId)
    return [SCENARIO_LABEL[plan.scenario], saving].filter(Boolean).join(" · ");
  const oneOff = scenario.oneOffs.find((o) => o.financingId === financing.id);
  if (!oneOff) return "Läuft mit der normalen Rate weiter";
  if (oneOff.funding === "existing") return `Wird von ${name(oneOff.fundingAccountId)} bezahlt`;
  return ["Ansparen", saving].filter(Boolean).join(" · ");
}

export type PayoffGoal = {
  /** What the money is for, in order. */
  payments: string[];
  steps: SavingStep[];
  /** Where it is put aside. */
  account?: string;
  /** What is there at the end of the plan's first month. */
  balance?: { amount: number; month: string };
  /** The result in one sentence, and whether it works out. */
  result: { ok: boolean; text: string };
};

/** How the money for one financing comes together; undefined if it just keeps paying its installments. */
export function payoffGoal(
  { plan, scenario }: ActiveRepaymentPlan,
  financing: FinancingSummary,
  name: (id: number) => string,
): PayoffGoal | undefined {
  const steps = savingSteps(scenario, financing.id);
  const pots = scenario.months.flatMap((m) =>
    m.pots.filter((p) => p.financingId === financing.id).map((p) => ({ ...p, month: m.month })),
  );
  const account = pots[0] && name(pots[0].accountId);
  const balance = pots[0] && { amount: pots[0].balance, month: pots[0].month };
  const oneOff = scenario.oneOffs.find((o) => o.financingId === financing.id);
  if (oneOff) {
    const missing = oneOff.amount - oneOff.saved;
    const from = name(oneOff.fundingAccountId);
    const existing = oneOff.funding === "existing";
    return {
      payments: [`${euro(oneOff.amount)} am ${formatDate(oneOff.dueDate)}`],
      steps,
      account,
      balance,
      result:
        missing > 0
          ? {
              ok: false,
              text: `${existing ? `Von ${from} kommen nur` : "Bis dahin sind nur"} ${euro(oneOff.saved)}${existing ? "" : " zusammen"}, es fehlen ${euro(missing)}.`,
            }
          : {
              ok: true,
              text: existing
                ? `Wird ganz von ${from} bezahlt, dafür legst du nichts zurück.`
                : "Bis dahin ist alles zusammen.",
            },
    };
  }
  if (plan.financingId !== financing.id) return undefined;
  const source = plan.choice.sourceAccountId;
  const savings = account ?? "";
  const payments = scenario.extraPayments.map((e) => {
    const parts = [
      ...(e.fromSavings > 0 ? [`${euro(e.fromSavings)} von ${savings}`] : []),
      ...(e.fromSource > 0 && source ? [`${euro(e.fromSource)} von ${name(source)}`] : []),
      ...(e.fromMain > 0 ? [`${euro(e.fromMain)} fehlen`] : []),
    ];
    return `Sondertilgung ${euro(e.amount)} am ${formatDate(e.date)}: ${parts.join(", ")}`;
  });
  if (scenario.finalPayment > 0 && financing.balloon)
    payments.push(
      `Schlussrate ${euro(scenario.finalPayment)} am ${formatDate(financing.balloon.dueDate)}`,
    );
  const short = scenario.extraPayments.reduce((sum, e) => sum + e.fromMain, 0);
  const loan = scenario.newLoan;
  const wanted = plan.scenario === "finance";
  return {
    payments,
    steps,
    account,
    balance,
    result:
      short > 0
        ? { ok: false, text: `Für die Sondertilgungen fehlen ${euro(short)}.` }
        : loan > 0
          ? {
              ok: wanted,
              text: wanted
                ? `Den Rest der Schlussrate finanzierst du neu: ${euro(loan)}.`
                : `Für die Schlussrate fehlen am Ende ${euro(loan)}.`,
            }
          : { ok: true, text: `Geht auf. Abbezahlt am ${formatDate(scenario.payoffDate)}.` },
  };
}

export type PlanChange = { label: string; before: string; after: string };

/** What putting a scenario in force would change, every row also if it stays the same. */
export function planChanges(
  active: ActiveRepaymentPlan | undefined,
  next: RepaymentScenario,
  financing: FinancingSummary,
  nextOneOffs: readonly { financingId: number; name: string }[] = next.oneOffs,
): PlanChange[] {
  const none = "–";
  const highest = (s: RepaymentScenario | undefined, id: number) => {
    const most = Math.max(0, ...(s ? savingSteps(s, id).map((step) => step.amount) : []));
    return most > 0 ? euro(most) : none;
  };
  const before = active?.scenario;
  const same = active?.plan.financingId === financing.id ? before : undefined;
  const extras = (s: RepaymentScenario | undefined) =>
    s && s.extraPayments.length > 0
      ? `${s.extraPayments.length} × zusammen ${euro(s.extraPayments.reduce((sum, e) => sum + e.amount, 0))}`
      : none;
  const loan = (s: RepaymentScenario | undefined) => (s && s.newLoan > 0 ? euro(s.newLoan) : none);
  return [
    { id: financing.id, name: financing.name },
    ...nextOneOffs.map((o) => ({ id: o.financingId, name: o.name })),
  ]
    .map((f) => ({
      label: `${f.name}, höchstens im Monat`,
      before: highest(before, f.id),
      after: highest(next, f.id),
    }))
    .concat([
      { label: "Sondertilgungen", before: extras(same), after: extras(next) },
      { label: "Neuer Kredit für die Schlussrate", before: loan(same), after: loan(next) },
      {
        label: `${financing.name} abbezahlt am`,
        before: same ? formatDate(same.payoffDate) : none,
        after: formatDate(next.payoffDate),
      },
    ])
    .filter((row) => row.before !== none || row.after !== none);
}

/** One choice per payment in one sum; an empty account means the plan's savings account. */
export type FundingForm = Record<string, { kind: RepaymentFunding["kind"]; accountId: string }>;

export function fundingForm(
  oneSum: readonly FinancingSummary[],
  saved: readonly RepaymentFunding[],
): FundingForm {
  return Object.fromEntries(
    oneSum.map((f) => {
      const row = saved.find((s) => s.financingId === f.id);
      return [f.id, { kind: row?.kind ?? "save", accountId: row ? String(row.accountId) : "" }];
    }),
  );
}

export function parseFundings(form: FundingForm): {
  value?: RepaymentFunding[];
  errors: Record<string, string>;
} {
  const errors: Record<string, string> = {};
  const value: RepaymentFunding[] = [];
  for (const [id, { kind, accountId }] of Object.entries(form)) {
    if (accountId) value.push({ financingId: Number(id), kind, accountId: Number(accountId) });
    else if (kind === "existing") errors[id] = "Bitte ein Konto wählen.";
  }
  return Object.keys(errors).length > 0 ? { errors } : { value, errors };
}
