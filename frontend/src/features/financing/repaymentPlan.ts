/**
 * Repayment plans (WP-57, ADR-0015): form parsing and texts. The scenarios are computed only by the server.
 */
import type {
  RepaymentAllocation,
  RepaymentChoice,
  RepaymentPlan,
  RepaymentScenario,
  RepaymentScenarioKind,
  RepaymentSettings,
  RepaymentSettingsView,
  RepaymentTransfer,
} from "../../api/types";
import { formatAmount, formatDate, monthName } from "../../lib/format";
import { cents, parseBalanceInput } from "../../lib/money";
import { centsInput, parsePermille, permilleInput } from "../savings-plan/model";

export const SCENARIO_LABEL: Record<RepaymentScenarioKind, string> = {
  finance: "Finanzieren",
  save: "Ansparen",
  continue: "Normal weiterzahlen",
  once: "Einmal tilgen",
  yearly: "Jährlich tilgen",
};

export const SCENARIO_TEXT: Record<RepaymentScenarioKind, string> = {
  finance: "Geld anlegen und für den Rest der Schlussrate einen neuen Kredit nehmen.",
  save: "Für die Schlussrate sparen, den Rest anlegen.",
  continue: "Keine Sondertilgung, die Rate läuft bis zum Ende.",
  once: "Eine Sondertilgung, danach wie gewohnt weiter.",
  yearly: "Jedes Jahr am selben Tag eine Extra-Tilgung.",
};

export type SettingsForm = {
  mainAccountId: string;
  monthlyAmount: string;
  buffer: string;
  firstAccountId: string;
  firstMonth: string;
  reserveAccountId: string;
  reserveTarget: string;
  savingsAccountId: string;
  depotAccountId: string;
  savingsShare: string;
  livingCosts: string;
  spendingAccountId: string;
  returnRate: string;
  gainsTax: string;
  savingsRate: string;
  fee: string;
  loanRate: string;
  loanMonths: string;
};

export type ChoiceForm = {
  sourceAccountId: string;
  onceAmount: string;
  onceDate: string;
  yearlyAmount: string;
  savingsMonthly: string;
};

export type Errors<T> = Partial<Record<keyof T, string>>;

const idText = (id: number | undefined) => (id === undefined ? "" : String(id));

/** The saved assumptions; before that what the standing orders suggest and general values, not personal ones. */
export function settingsForm({ settings: s, suggestion }: RepaymentSettingsView): SettingsForm {
  if (!s) {
    const reserve = idText(suggestion.reserveAccountId);
    return {
      mainAccountId: idText(suggestion.mainAccountId),
      monthlyAmount:
        suggestion.monthlyAmount === undefined ? "" : centsInput(suggestion.monthlyAmount),
      buffer: "0",
      firstAccountId: "",
      firstMonth: "",
      reserveAccountId: reserve,
      reserveTarget: "",
      savingsAccountId: reserve,
      depotAccountId: idText(suggestion.depotAccountId),
      savingsShare: "0",
      livingCosts: "",
      spendingAccountId: idText(suggestion.spendingAccountId),
      returnRate: "5,0",
      gainsTax: "18,5",
      savingsRate: "2,0",
      fee: "1,0",
      loanRate: "6,0",
      loanMonths: "48",
    };
  }
  return {
    mainAccountId: idText(s.mainAccountId),
    monthlyAmount: s.monthlyAmount === undefined ? "" : centsInput(s.monthlyAmount),
    buffer: centsInput(s.buffer ?? 0),
    firstAccountId: idText(s.firstAccountId),
    firstMonth: s.firstMonth ?? "",
    reserveAccountId: idText(s.reserveAccountId),
    reserveTarget: centsInput(s.reserveTarget),
    savingsAccountId: idText(s.savingsAccountId),
    depotAccountId: idText(s.depotAccountId),
    savingsShare: centsInput(s.savingsShare),
    livingCosts: centsInput(s.livingCosts),
    spendingAccountId: idText(s.spendingAccountId),
    returnRate: permilleInput(s.returnPermille),
    gainsTax: permilleInput(s.gainsTaxPermille),
    savingsRate: permilleInput(s.savingsPermille),
    fee: permilleInput(s.feePermille),
    loanRate: permilleInput(s.loanPermille),
    loanMonths: String(s.loanMonths),
  };
}

/** The saved plan's figures, or empty ones from the suggested account and the next due date on. */
export function choiceForm(
  plan: RepaymentPlan | undefined,
  source: number | undefined,
  date: string,
): ChoiceForm {
  const c = plan?.choice;
  return {
    sourceAccountId: idText(c?.sourceAccountId ?? source),
    onceAmount: c?.onceAmount ? centsInput(c.onceAmount) : "",
    onceDate: c?.onceDate ?? date,
    yearlyAmount: c?.yearlyAmount ? centsInput(c.yearlyAmount) : "",
    savingsMonthly: c?.savingsMonthly === undefined ? "" : centsInput(c.savingsMonthly),
  };
}

const notNegative = (text: string) => {
  const value = parseBalanceInput(text);
  return value === null || value < 0 ? null : value;
};

export function parseSettings(form: SettingsForm): {
  value?: RepaymentSettings;
  errors: Errors<SettingsForm>;
} {
  const errors: Errors<SettingsForm> = {};
  const account = (field: keyof SettingsForm) => {
    if (!form[field]) errors[field] = "Bitte ein Konto wählen.";
    return Number(form[field]);
  };
  const amount = (field: keyof SettingsForm) => {
    const value = notNegative(form[field]);
    if (value === null) errors[field] = "Bitte einen Betrag eingeben, sonst 0.";
    return value ?? 0;
  };
  const percent = (field: keyof SettingsForm, min: number, max: number) => {
    const value = parsePermille(form[field], min * 10, max * 10);
    if (value === null)
      errors[field] = `${String(min).replace("-", "−")} bis ${max} %, eine Nachkommastelle.`;
    return value ?? 0;
  };
  const automatic = !form.monthlyAmount.trim();
  const value: RepaymentSettings = {
    mainAccountId: account("mainAccountId"),
    ...(automatic ? { buffer: amount("buffer") } : { monthlyAmount: amount("monthlyAmount") }),
    reserveAccountId: account("reserveAccountId"),
    reserveTarget: amount("reserveTarget"),
    savingsAccountId: account("savingsAccountId"),
    depotAccountId: account("depotAccountId"),
    savingsShare: amount("savingsShare"),
    livingCosts: amount("livingCosts"),
    returnPermille: percent("returnRate", -20, 20),
    gainsTaxPermille: percent("gainsTax", 0, 50),
    savingsPermille: percent("savingsRate", 0, 20),
    feePermille: percent("fee", 0, 10),
    loanPermille: percent("loanRate", 0, 30),
    loanMonths: /^\d{1,3}$/.test(form.loanMonths.trim()) ? Number(form.loanMonths) : 0,
  };
  if (value.loanMonths < 1 || value.loanMonths > 360) errors.loanMonths = "1 bis 360 Monate.";
  if (
    !errors.savingsShare &&
    !errors.monthlyAmount &&
    value.monthlyAmount !== undefined &&
    value.savingsShare > value.monthlyAmount
  )
    errors.savingsShare = "Höchstens der monatliche Betrag.";
  if (form.spendingAccountId) value.spendingAccountId = Number(form.spendingAccountId);
  if (form.firstAccountId) {
    value.firstAccountId = Number(form.firstAccountId);
    value.firstMonth = form.firstMonth;
    if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(form.firstMonth))
      errors.firstMonth = "Bitte einen Monat wählen.";
  }
  return Object.keys(errors).length > 0 ? { errors } : { value, errors };
}

/** Empty amounts mean 0: that scenario is left out. The date is checked by the server, a saved one may be past. */
export function parseChoice(form: ChoiceForm): {
  value?: RepaymentChoice;
  errors: Errors<ChoiceForm>;
} {
  const errors: Errors<ChoiceForm> = {};
  const amount = (field: "onceAmount" | "yearlyAmount" | "savingsMonthly") => {
    if (!form[field].trim()) return undefined;
    const value = notNegative(form[field]);
    if (value === null) errors[field] = "Bitte einen Betrag eingeben oder leer lassen.";
    return value ?? 0;
  };
  const once = amount("onceAmount") ?? 0;
  const yearly = amount("yearlyAmount") ?? 0;
  const savings = amount("savingsMonthly");
  if (once > 0 || yearly > 0) {
    if (!form.onceDate) errors.onceDate = "Bitte ein Datum wählen.";
    if (!form.sourceAccountId) errors.sourceAccountId = "Bitte ein Konto wählen.";
  }
  if (Object.keys(errors).length > 0) return { errors };
  return {
    errors,
    value: {
      onceAmount: once,
      yearlyAmount: yearly,
      ...((once > 0 || yearly > 0) && {
        onceDate: form.onceDate,
        sourceAccountId: Number(form.sourceAccountId),
      }),
      ...(savings !== undefined && { savingsMonthly: savings }),
    },
  };
}

const euro = (value: number) => formatAmount(cents(value));

/** One line about a saved plan, e.g. "2.000,00 € am 10.02.2027 · danach 500,00 € pro Jahr". */
export function planText({ scenario, choice }: RepaymentPlan): string {
  if (scenario !== "once" && scenario !== "yearly") return "";
  const once =
    choice.onceAmount > 0 && choice.onceDate
      ? `${euro(choice.onceAmount)} am ${formatDate(choice.onceDate)}`
      : "";
  if (scenario === "once") return once;
  const yearly = `${euro(choice.yearlyAmount)} pro Jahr`;
  return once ? `${once} · danach ${yearly}` : yearly;
}

export const month = (iso: string) => `${monthName(Number(iso.slice(5, 7)))} ${iso.slice(0, 4)}`;

/** "Januar 2027" or "Mai 2027 bis Februar 2031". */
export function phaseTitle({ from, to }: { from: string; to: string }): string {
  return from.slice(0, 7) === to.slice(0, 7) ? month(from) : `${month(from)} bis ${month(to)}`;
}

/** All accounts and depots at that point, without debts and before tax: the wealth the rest of the app shows. */
export const moneyAt = (p: RepaymentScenario["course"][number]) =>
  p.balances.reduce((sum, balance) => sum + balance, 0);

export type SavingsPlan = {
  columns: { key: string; label: string }[];
  /** Today first, then every period with the same amounts. */
  rows: SavingsRow[];
};

export type SavingsRow = {
  title: string;
  from: string;
  to: string;
  /** By column key. */
  amounts: Record<string, number>;
  transfers: readonly (RepaymentTransfer & { purpose?: RepaymentAllocation["purpose"] })[];
};

/** The monthly transfers by what they are for; up to `until`, after that only a new loan would run on. */
export function savingsPlan(
  s: RepaymentScenario,
  today: readonly RepaymentTransfer[],
  settings: RepaymentSettings,
  financing: string,
  name: (id: number) => string,
  until?: string,
): SavingsPlan {
  const account = (id: number) => ({ key: `account-${id}`, label: name(id) });
  const reserve = { key: "reserve", label: "Notgroschen" };
  const loan = { key: "financing", label: financing };
  const oneOffs = s.oneOffs.map((o) => ({ key: `one-off-${o.financingId}`, label: o.name }));
  const column = (t: RepaymentAllocation) => {
    if (t.purpose === "reserve") return reserve;
    if (t.purpose === "financing") return loan;
    if (t.purpose === "one_off")
      return oneOffs.find((o) => o.key === `one-off-${t.financingId}`) ?? account(t.accountId);
    return account(t.accountId);
  };
  const add = (list: readonly { key: string; amount: number }[]) => {
    const amounts: Record<string, number> = {};
    for (const { key, amount } of list) amounts[key] = (amounts[key] ?? 0) + amount;
    return amounts;
  };
  const now = s.course[0]!.date;
  const rows: SavingsRow[] = [
    {
      title: "Heute",
      from: now,
      to: now,
      transfers: today,
      amounts: add(
        today.map((t) => ({
          key: t.accountId === settings.reserveAccountId ? reserve.key : account(t.accountId).key,
          amount: t.amount,
        })),
      ),
    },
    ...s.phases
      .filter((p) => !until || p.from <= until)
      .map((p) => ({ ...p, to: until && p.to > until ? until : p.to }))
      .map((p) => ({
        title: phaseTitle(p),
        from: p.from,
        to: p.to,
        transfers: p.transfers,
        amounts: add(p.transfers.map((t) => ({ key: column(t).key, amount: t.amount }))),
      })),
  ];
  const others = [...today, ...s.phases.flatMap((p) => p.transfers)].map((t) => t.accountId);
  const columns = [
    account(settings.depotAccountId),
    ...oneOffs,
    reserve,
    loan,
    ...[...new Set(others)].sort((a, b) => a - b).map(account),
  ].filter(
    (c, n, all) =>
      all.findIndex((other) => other.key === c.key) === n && rows.some((r) => r.amounts[c.key]),
  );
  return { columns, rows };
}

/** What each amount is for and until when, in words. */
export function savingsGoals(
  s: RepaymentScenario,
  settings: RepaymentSettings,
  financing: string,
  name: (id: number) => string,
): { label: string; text: string }[] {
  const last = (purpose: RepaymentAllocation["purpose"]) =>
    s.phases.filter((p) => p.transfers.some((t) => t.purpose === purpose)).at(-1);
  const goals = s.oneOffs.map((o) => ({
    label: o.name,
    text:
      o.funding === "existing"
        ? `${euro(o.amount)}, fällig im ${month(o.dueDate)}. Davon kommen ${euro(o.saved)} von ${name(o.fundingAccountId)}.`
        : o.saved >= o.amount
          ? `${euro(o.amount)}, fällig im ${month(o.dueDate)}. Bis dahin ist alles zusammen.`
          : `${euro(o.amount)}, fällig im ${month(o.dueDate)}. Zurückgelegt sind bis dahin nur ${euro(o.saved)}.`,
  }));
  const reserve = last("reserve");
  if (!reserve && settings.reserveTarget > 0 && s.phases.length > 0)
    goals.push({
      label: "Notgroschen",
      text: `${euro(settings.reserveTarget)} sind ab ${month(s.phases[0]!.from)} schon da, dafür legst du nichts mehr zurück.`,
    });
  if (reserve)
    goals.push({
      label: "Notgroschen",
      text: `bis ${euro(settings.reserveTarget)} auf ${name(settings.reserveAccountId)} liegen, das ist im ${month(reserve.to)} so weit.`,
    });
  if (last("financing")) {
    const yearly = s.kind === "yearly" ? s.extraPayments.at(-1) : undefined;
    const balloon = s.finalPayment > 0 ? `die Schlussrate von ${euro(s.finalPayment)}` : "";
    const text =
      s.kind === "finance"
        ? `für ${balloon}. Was am Ende fehlt, finanzierst du weiter: ${euro(s.newLoan)}.`
        : yearly
          ? `für jedes Jahr ${euro(yearly.amount + yearly.fee)} Sondertilgung mit Gebühr${balloon && ` und ${balloon}`}.`
          : `für ${balloon}.`;
    goals.push({ label: financing, text });
  }
  goals.push({
    label: name(settings.depotAccountId),
    text: "dein Sparplan. Er bekommt alles, was übrig bleibt.",
  });
  return goals;
}

/**
 * Where the financing itself ends in the course, if the comparison runs on for a new loan; otherwise undefined.
 * `balloonDate` is the day of the financing's last payment.
 */
export function financingEnd(
  scenarios: readonly RepaymentScenario[],
  balloonDate: string | undefined,
): number | undefined {
  if (!balloonDate || !scenarios.some((s) => s.newLoan > 0)) return undefined;
  const index = scenarios[0]!.course
    .map((p) => p.date.slice(0, 7))
    .lastIndexOf(balloonDate.slice(0, 7));
  return index === -1 ? undefined : index;
}

/** The result in one sentence; nothing to say about a single scenario. */
export function verdict(scenarios: readonly RepaymentScenario[]): string | undefined {
  if (scenarios.length < 2) return undefined;
  const ranked = [...scenarios].sort((a, b) => b.wealth - a.wealth);
  const labels = ranked.filter((s) => s.closeToBest).map((s) => SCENARIO_LABEL[s.kind]);
  if (labels.length === 1)
    return `„${labels[0]}“ liegt vorn, ${euro(-ranked[1]!.differenceToBest)} vor „${SCENARIO_LABEL[ranked[1]!.kind]}“.`;
  const names = labels.map((label) => `„${label}“`);
  return `${names.slice(0, -1).join(", ")} und ${names.at(-1)} sind praktisch gleichauf: weniger als 500 € Unterschied.`;
}

/** The mark of a scenario: only a clear winner is called that. */
export function mark(
  s: RepaymentScenario,
  scenarios: readonly RepaymentScenario[],
): string | undefined {
  if (scenarios.length < 2 || !s.closeToBest) return undefined;
  return scenarios.filter((other) => other.closeToBest).length > 1
    ? "Praktisch gleich"
    : "Höchstes Vermögen";
}

/** What doesn't work out in a scenario, as sentences. */
export function warnings(
  s: RepaymentScenario,
  name: (id: number) => string,
  main: number,
): string[] {
  const result = s.overdrafts.map(
    (o) => `${name(o.accountId)} rutscht im ${month(o.date)} ins Minus.`,
  );
  for (const e of s.extraPayments) {
    if (e.fromMain > 0)
      result.push(
        `Für die Sondertilgung am ${formatDate(e.date)} fehlen ${euro(e.fromMain)}, sie kommen von ${name(main)}.`,
      );
  }
  for (const o of s.oneOffs) {
    if (o.saved < o.amount)
      result.push(`Für ${o.name} fehlen im ${month(o.dueDate)} ${euro(o.amount - o.saved)}.`);
  }
  if (s.kind !== "finance" && s.newLoan > 0)
    result.push(`Für die Schlussrate fehlen am Ende ${euro(s.newLoan)}.`);
  return result;
}
