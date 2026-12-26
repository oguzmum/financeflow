/**
 * Financings (WP-42, ADR-0010): form parsing and validation, labels, and the views on the server's computed schedule
 * (years, paid share, chart points). The schedule itself is computed only by the server.
 */
import type {
  FinancingCreate,
  FinancingPayment,
  FinancingSummary,
  OccurrenceStatus,
} from "../../api/types";
import { formatDate, todayIso } from "../../lib/format";
import { parseAmountInput, parseBalanceInput } from "../../lib/money";

export const NAME_MAX = 60;
export const NOTE_MAX = 200;

/** No-break space between number and `%` (as `Intl` does before `€`). */
const NBSP = String.fromCharCode(0xa0);

export const PAYMENT_STATUS_LABEL: Record<OccurrenceStatus, string> = {
  planned: "geplant",
  booked: "gebucht",
  skipped: "ausgesetzt",
  not_booked: "vor Buchungsbeginn",
};

const RATE_FORMAT = new Intl.NumberFormat("de-DE", {
  minimumFractionDigits: 3,
  maximumFractionDigits: 3,
});

/** `4.99` → `4,990 %` (rates always with three decimals, as in the design). */
export function formatRate(rate: number): string {
  return `${RATE_FORMAT.format(rate)}${NBSP}%`;
}

/**
 * A typed-in interest rate (`4,99`, `4.99`, `3,600 %`, `0`) → % p.a. with at most 3 decimals, 0–30; `null` otherwise.
 */
export function parseRate(text: string): number | null {
  const match = /^(\d{1,2})(?:[.,](\d{1,3}))?$/.exec(text.trim().replace(/\s*%$/, ""));
  if (!match) return null;
  const value = Number(`${match[1]}.${match[2] ?? "0"}`);
  return value <= 30 ? value : null;
}

/** `2034-05-30` → `05/2034` */
export function monthYearSlash(iso: string): string {
  return `${iso.slice(5, 7)}/${iso.slice(0, 4)}`;
}

/** A one-off payment (Einmalzahlung): no monthly rate, the whole amount is due once. */
export function isOneOff(f: Pick<FinancingSummary, "installment">): boolean {
  return f.installment === 0;
}

/** Share of the principal paid off, 0–1 (a check above the principal counts as 0). */
export function paidShare(f: Pick<FinancingSummary, "principal" | "remainingToday">): number {
  if (f.principal <= 0) return 0;
  return Math.min(1, Math.max(0, (f.principal - f.remainingToday) / f.principal));
}

/** `0.045` → `4,5 %` */
export function formatShare(share: number): string {
  return `${new Intl.NumberFormat("de-DE", { maximumFractionDigits: 1 }).format(share * 100)}${NBSP}%`;
}

/** Running ones first; paid-off ones go into their own collapsible section. */
export function splitFinancings(list: readonly FinancingSummary[]): {
  running: FinancingSummary[];
  paidOff: FinancingSummary[];
} {
  return {
    running: list.filter((f) => !f.paidOff),
    paidOff: list.filter((f) => f.paidOff),
  };
}

/** The "Ende" column: Zinsbindung, Schlussrate or the payoff date. */
export function endText(f: FinancingSummary): { main: string; sub?: string } {
  if (isOneOff(f)) {
    return { main: formatDate(f.payoffDate), sub: f.paidOff ? "abbezahlt" : "fällig" };
  }
  if (f.fixedRateEnd && f.assumedRate !== undefined) {
    return {
      main: `Zinsbindung bis ${formatDate(f.fixedRateEnd)}`,
      sub: `danach Annahme ${formatRate(f.assumedRate)}`,
    };
  }
  if (f.balloon) {
    return { main: formatDate(f.payoffDate), sub: "Schlussrate" };
  }
  return {
    main: formatDate(f.payoffDate),
    sub: f.paidOff
      ? "abbezahlt"
      : f.installmentsLeft === 1
        ? "noch 1 Rate"
        : `noch ${f.installmentsLeft} Raten`,
  };
}

/** The sub line under the name: rate and what's special. */
export function kindText(f: FinancingSummary): string {
  return [
    isOneOff(f) ? "Einmalzahlung" : formatRate(f.interestRate),
    f.balloon && !isOneOff(f) && "mit Schlussrate",
    f.hasExtraPayments && "Sondertilgung geplant",
  ]
    .filter(Boolean)
    .join(" · ");
}

// --- schedule ---------------------------------------------------------------------------------------------------------

export type YearGroup = {
  year: number;
  rows: FinancingPayment[];
  installments: number;
  extras: number;
  remainingEnd: number;
  allBooked: boolean;
  assumed: boolean;
};

/** The schedule grouped by calendar year, oldest first. */
export function groupByYear(rows: readonly FinancingPayment[]): YearGroup[] {
  const groups: YearGroup[] = [];
  for (const row of rows) {
    const year = Number(row.dueDate.slice(0, 4));
    let group = groups.at(-1);
    if (!group || group.year !== year) {
      group = {
        year,
        rows: [],
        installments: 0,
        extras: 0,
        remainingEnd: 0,
        allBooked: true,
        assumed: false,
      };
      groups.push(group);
    }
    group.rows.push(row);
    if (row.kind === "extra") group.extras++;
    else group.installments++;
    group.remainingEnd = row.remaining;
    group.allBooked &&= row.status === "booked" || row.status === "not_booked";
    group.assumed ||= row.assumed;
  }
  return groups;
}

/** Years open at first: all for short schedules (≤ 2 years), else the year of the next payment (or the last one). */
export function initiallyOpenYears(groups: readonly YearGroup[], today: string): Set<number> {
  if (groups.length <= 2) return new Set(groups.map((g) => g.year));
  const next = groups.find((g) => g.rows.some((r) => r.dueDate > today)) ?? groups.at(-1);
  return new Set(next ? [next.year] : []);
}

/** Label of a row's kind: "Einmalzahlung", "Schlussrate", "Letzte Rate", "Sondertilgung" or nothing for a regular one. */
export function rowLabel(row: FinancingPayment, oneOff = false): string | undefined {
  if (row.kind === "extra") return "Sondertilgung";
  if (oneOff) return "Einmalzahlung";
  if (row.balloon) return "Schlussrate";
  if (row.last) return "Letzte Rate";
  return undefined;
}

/** Remaining debt over time for the chart: start, then after every payment. */
export function debtPoints(
  principal: number,
  firstDueDate: string,
  rows: readonly FinancingPayment[],
): { date: string; remaining: number; assumed: boolean; extra: boolean }[] {
  return [
    { date: firstDueDate, remaining: principal, assumed: false, extra: false },
    ...rows.map((r) => ({
      date: r.dueDate,
      remaining: r.remaining,
      assumed: r.assumed,
      extra: r.kind === "extra",
    })),
  ];
}

// --- create form ------------------------------------------------------------------------------------------------------

/** Monthly rates, or the whole amount once on `firstDueDate` (the other rate fields are ignored then). */
export type FinancingMode = "installments" | "once";

export type FinancingForm = {
  mode: FinancingMode;
  name: string;
  accountId: string;
  categoryId: string;
  principal: string;
  interestRate: string;
  installment: string;
  firstDueDate: string;
  lastDueDate: string;
  fixedRateEnd: string;
  followUpRate: string;
  remainingToday: string;
  note: string;
};

export type FinancingField = keyof FinancingForm;
export type FinancingErrors = Partial<Record<FinancingField, string>>;

export function emptyFinancingForm(accountId = ""): FinancingForm {
  return {
    mode: "installments",
    name: "",
    accountId,
    categoryId: "",
    principal: "",
    interestRate: "",
    installment: "",
    firstDueDate: "",
    lastDueDate: "",
    fixedRateEnd: "",
    followUpRate: "",
    remainingToday: "",
    note: "",
  };
}

/** The form as it counts: a one-off payment is a financing without rate and interest, due once. */
function effective(form: FinancingForm): FinancingForm {
  if (form.mode === "installments") return form;
  return {
    ...form,
    interestRate: "0",
    installment: "0",
    lastDueDate: form.firstDueDate,
    fixedRateEnd: "",
    followUpRate: "",
    remainingToday: "",
  };
}

/** Checks the form; returns the request body or the field errors (German). */
export function validateFinancingForm(
  entered: FinancingForm,
): { input: FinancingCreate; errors?: undefined } | { input?: undefined; errors: FinancingErrors } {
  const form = effective(entered);
  const once = form.mode === "once";
  const errors: FinancingErrors = {};
  const name = form.name.trim();
  if (!name) errors.name = "Bitte einen Namen eingeben.";
  else if (name.length > NAME_MAX) errors.name = `Höchstens ${NAME_MAX} Zeichen.`;
  if (!form.accountId) errors.accountId = "Bitte ein Konto wählen.";
  if (!form.categoryId) errors.categoryId = "Bitte eine Kategorie wählen.";
  const principal = parseAmountInput(form.principal);
  if (principal === null)
    errors.principal = "Bitte einen Betrag größer 0 eingeben, z. B. 24.000,00.";
  const rate = parseRate(form.interestRate);
  if (rate === null) errors.interestRate = "Bitte den Zins in % eingeben, z. B. 4,99 (0 für 0 %).";
  const installment = once ? 0 : parseAmountInput(form.installment);
  if (installment === null) errors.installment = "Bitte die monatliche Rate eingeben.";
  if (!form.firstDueDate)
    errors.firstDueDate = once
      ? "Bitte das Datum der Zahlung eingeben."
      : "Bitte das Datum der ersten Rate eingeben.";
  else if (once && form.firstDueDate < todayIso())
    errors.firstDueDate = "Bitte heute oder ein späteres Datum wählen.";
  if (form.lastDueDate && form.firstDueDate && form.lastDueDate < form.firstDueDate)
    errors.lastDueDate = "Die Schlussrate liegt vor der ersten Rate.";
  const followUp = form.followUpRate.trim() ? parseRate(form.followUpRate) : undefined;
  if (form.fixedRateEnd && !form.followUpRate.trim())
    errors.followUpRate = "Bitte einen angenommenen Anschlusszins eingeben.";
  else if (followUp === null) errors.followUpRate = "Bitte den Zins in % eingeben, z. B. 4,0.";
  else if (followUp !== undefined && !form.fixedRateEnd)
    errors.fixedRateEnd = "Bitte das Ende der Zinsbindung eingeben.";
  const remaining = form.remainingToday.trim() ? parseBalanceInput(form.remainingToday) : undefined;
  if (remaining === null || (remaining !== undefined && remaining < 0))
    errors.remainingToday = "Bitte die Restschuld als Betrag eingeben.";
  const note = form.note.trim();
  if (note.length > NOTE_MAX) errors.note = `Höchstens ${NOTE_MAX} Zeichen.`;

  if (Object.keys(errors).length > 0) return { errors };
  return {
    input: {
      name,
      accountId: Number(form.accountId),
      categoryId: Number(form.categoryId),
      principal: principal!,
      interestRate: rate!,
      installment: installment!,
      firstDueDate: form.firstDueDate,
      ...(form.lastDueDate && { lastDueDate: form.lastDueDate }),
      ...(form.fixedRateEnd && { fixedRateEnd: form.fixedRateEnd, followUpRate: followUp! }),
      ...(remaining !== undefined && remaining !== null && { remainingToday: remaining }),
      ...(note && { note }),
    },
  };
}

/** A server message on create → the field it belongs to, if it's recognizable. */
export function serverFinancingField(message: string): FinancingField | undefined {
  if (/Datum der Einmalzahlung/.test(message)) return "firstDueDate";
  if (/Schlussrate|Ratentermin/.test(message)) return "lastDueDate";
  if (/Zinsbindung/.test(message)) return "fixedRateEnd";
  if (/Anschlusszins/.test(message)) return "followUpRate";
  if (/Rate deckt|Rate darf|100 Jahren/.test(message)) return "installment";
  if (/Sollzins/.test(message)) return "interestRate";
  if (/Darlehensbetrag/.test(message)) return "principal";
  if (/Restschuld/.test(message)) return "remainingToday";
  if (/Name/.test(message)) return "name";
  if (/Kategorie/.test(message)) return "categoryId";
  if (/Konto/.test(message)) return "accountId";
  return undefined;
}
