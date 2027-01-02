/** What to transfer in one month of a repayment plan (WP-58). The amounts come from the server, this only words them. */
import type {
  FinancingSummary,
  RepaymentPot,
  RepaymentScenario,
  RepaymentSettings,
  RepaymentTransfer,
} from "../../api/types";
import { formatAmount, formatDate } from "../../lib/format";
import { cents } from "../../lib/money";
import { month } from "./repaymentPlan";

const euro = (value: number) => formatAmount(cents(value));

export type PlanContext = {
  scenario: RepaymentScenario;
  settings: RepaymentSettings;
  financing: FinancingSummary;
  /** The monthly transfers today: what the first month is compared to. */
  today: readonly RepaymentTransfer[];
  /** Where extra payments come from. */
  source?: number;
  /** The account for the yearly costs, if one is marked. */
  annualCosts?: number;
  name: (id: number) => string;
};

export type TransferRow = {
  key: string;
  label: string;
  /** Only if it isn't the label already. */
  account?: string;
  amount: number;
  /** Of the month before. */
  before: number;
  /** At the end of the month; absent for money that is spent. */
  balance?: number;
  target?: number;
};

export type MonthTransfers = {
  rows: TransferRow[];
  /** Pots that get nothing this month or the month before. */
  resting: TransferRow[];
  total: number;
  left: number;
  /** Single transfers this month, as sentences. */
  once: string[];
  /** What changes next and when the goals are reached. */
  outlook: string[];
};

const keyOf = (p: RepaymentPot) => `${p.purpose}-${p.accountId}-${p.financingId ?? ""}`;

/** `text` is a month like 2027-02; undefined if the plan says nothing about it. */
export function monthTransfers(context: PlanContext, text: string): MonthTransfers | undefined {
  const { scenario, settings, financing, today, source, annualCosts, name } = context;
  const index = scenario.months.findIndex((m) => m.month.slice(0, 7) === text);
  const current = scenario.months[index];
  if (!current) return undefined;
  const main = name(settings.mainAccountId);
  const previous = scenario.months[index - 1];

  const oneOff = (p: RepaymentPot) =>
    p.purpose === "one_off"
      ? scenario.oneOffs.find((o) => o.financingId === p.financingId)
      : undefined;
  const label = (p: RepaymentPot) => {
    if (p.purpose === "reserve") return "Notgroschen";
    if (p.purpose === "financing") return financing.name;
    return oneOff(p)?.name ?? name(p.accountId);
  };
  const before = (p: RepaymentPot) => {
    if (previous) return previous.pots.find((other) => keyOf(other) === keyOf(p))?.amount ?? 0;
    if (p.purpose === "one_off" || p.purpose === "financing") return 0;
    return today.find((t) => t.accountId === p.accountId)?.amount ?? 0;
  };
  const row = (p: RepaymentPot, amount = p.amount) => ({
    key: keyOf(p),
    label: label(p),
    account: name(p.accountId) === label(p) ? undefined : name(p.accountId),
    amount,
    before: before(p),
    balance: p.accountId === settings.spendingAccountId ? undefined : p.balance,
    target: p.purpose === "reserve" ? settings.reserveTarget : oneOff(p)?.amount,
  });
  // a pot can be gone this month although it got money the month before
  const gone = (previous?.pots ?? []).filter(
    (p) => p.amount > 0 && !current.pots.some((other) => keyOf(other) === keyOf(p)),
  );
  const all: TransferRow[] = [
    ...current.pots.map((p) => row(p)),
    ...gone.map((p) => ({ ...row(p, 0), balance: undefined })),
  ];
  const moves = (row: TransferRow) => row.amount > 0 || row.before > 0;

  return {
    rows: all.filter(moves),
    resting: all.filter((row) => !moves(row) && row.balance),
    total: current.pots.reduce((sum, p) => sum + p.amount, 0),
    left: current.left,
    once: once(),
    outlook: outlook(),
  };

  function once(): string[] {
    const savings = name(settings.savingsAccountId);
    const payer = financing.account.name;
    const result: string[] = [];
    if (current!.annualCosts > 0 && annualCosts !== undefined)
      result.push(
        `${euro(current!.annualCosts)} von ${name(annualCosts)} auf ${main}, für die jährlichen Kosten in diesem Monat.`,
      );
    for (const o of scenario.oneOffs)
      if (o.dueDate.slice(0, 7) === text && o.saved > 0)
        result.push(
          `${euro(o.saved)} von ${name(o.fundingAccountId)} holen, für ${o.name} am ${formatDate(o.dueDate)}.`,
        );
    for (const e of scenario.extraPayments) {
      if (e.date.slice(0, 7) !== text) continue;
      const parts = [
        ...(e.fromSavings > 0 ? [`${euro(e.fromSavings)} von ${savings}`] : []),
        ...(e.fromSource > 0 && source ? [`${euro(e.fromSource)} von ${name(source)}`] : []),
      ];
      if (parts.length > 0)
        result.push(
          `${parts.join(" und ")} auf ${payer}, für die Sondertilgung am ${formatDate(e.date)}.`,
        );
    }
    const balloon = financing.balloon?.dueDate;
    const saved = scenario.finalPayment - scenario.newLoan;
    if (balloon?.slice(0, 7) === text && saved > 0)
      result.push(
        `${euro(saved)} von ${savings} auf ${payer}, für die Schlussrate am ${formatDate(balloon)}.`,
      );
    return result;
  }

  function outlook(): string[] {
    const result: string[] = [];
    const amounts = (m: (typeof scenario.months)[number]) =>
      new Map(m.pots.map((p) => [keyOf(p), p.amount]));
    const now = amounts(current!);
    const next = scenario.months.slice(index + 1).find((m) => {
      const then = amounts(m);
      return [...new Set([...now.keys(), ...then.keys()])].some(
        (key) => (now.get(key) ?? 0) !== (then.get(key) ?? 0),
      );
    });
    if (next) result.push(`Nächste Änderung: ${month(next.month)}`);
    const full = scenario.months.find((m) =>
      m.pots.some((p) => p.purpose === "reserve" && p.balance >= settings.reserveTarget),
    );
    if (full && settings.reserveTarget > 0 && full.month >= current!.month)
      result.push(`Notgroschen voll: ${month(full.month)}`);
    for (const o of scenario.oneOffs)
      if (o.dueDate.slice(0, 7) >= text) result.push(`${o.name} bezahlt: ${month(o.dueDate)}`);
    if (scenario.payoffDate.slice(0, 7) >= text)
      result.push(`${financing.name} abbezahlt: ${month(scenario.payoffDate)}`);
    return result;
  }
}

/** The scenario without the months after the financing ends, when only a new loan would run on. */
export const upToEnd = (s: RepaymentScenario, end: number | undefined): RepaymentScenario =>
  end === undefined ? s : { ...s, months: s.months.filter((m) => m.month <= s.course[end]!.date) };
