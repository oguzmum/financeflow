/**
 * Whether the savings of a repayment plan fit the standing orders (WP-57): income − costs − installments − living costs
 * − savings on the main account. Counts like the "Alle" list of the standing orders: rarer costs as a monthly share, and
 * what goes to the annual-costs account comes off the costs it pays.
 */
import type { FinancingSummary, RepaymentSettings, StandingOrderSummary } from "../../api/types";
import {
  type YearMonth,
  monthDue,
  monthOf,
  monthParam,
  monthlyAmount,
  stepMonth,
} from "../standing-orders/model";
import { isOneOff } from "./model";
import type { SavingsRow } from "./repaymentPlan";

export type BudgetItem = { key: string; name: string; amount: number };

export type Budget = {
  title: string;
  /** The month with the least left in the period; everything else is about this month. */
  month: string;
  income: BudgetItem[];
  costs: BudgetItem[];
  installments: BudgetItem[];
  livingCosts: number;
  savings: number;
  left: number;
};

const POT = "pot";

export const sumOf = (items: readonly BudgetItem[]) => items.reduce((sum, i) => sum + i.amount, 0);

function runs(order: StandingOrderSummary, month: YearMonth): boolean {
  if (order.interval === "monthly") return monthDue(order, month).due !== undefined;
  const text = monthParam(month);
  return (
    order.anchorDate.slice(0, 7) <= text && (!order.endDate || order.endDate.slice(0, 7) >= text)
  );
}

/** One budget per savings row, for its tightest month. */
export function budgets(
  rows: readonly SavingsRow[],
  orders: readonly StandingOrderSummary[],
  financings: readonly FinancingSummary[],
  settings: RepaymentSettings,
  annualCosts: ReadonlySet<number>,
): Budget[] {
  const main = settings.mainAccountId;
  const item = (o: StandingOrderSummary): BudgetItem => ({
    key: `order-${o.id}`,
    name: o.interval === "monthly" ? o.name : `${o.name} (anteilig)`,
    amount: monthlyAmount(o),
  });

  /** The regular transfer for annual costs; what is saved on the same account for something else counts. */
  const isPot = (t: SavingsRow["transfers"][number]) =>
    annualCosts.has(t.accountId) &&
    (t.purpose ? t.purpose === "other" : t.accountId !== settings.reserveAccountId);

  const at = (row: SavingsRow, month: YearMonth): Budget => {
    const text = monthParam(month);
    const active = orders.filter((o) => !o.ended && runs(o, month));
    const income = active.filter((o) =>
      o.kind === "income" ? o.account.id === main : o.toAccount?.id === main,
    );
    // monthly transfers are the savings themselves
    const costs = active.filter(
      (o) =>
        o.account.id === main &&
        (o.kind === "expense" || (o.kind === "transfer" && o.interval !== "monthly")),
    );
    const installments = financings
      .filter((f) => f.account.id === main && !isOneOff(f))
      .filter((f) => f.firstDueDate.slice(0, 7) <= text && f.payoffDate.slice(0, 7) >= text)
      .map((f) => ({ key: `financing-${f.id}`, name: f.name, amount: f.installment }));
    const savings = row.transfers.reduce((sum, t) => sum + t.amount, 0);
    // rarer costs are paid from what goes to the annual-costs account, so that part leaves the main account only once
    const pot = Math.min(
      row.transfers.filter(isPot).reduce((sum, t) => sum + t.amount, 0),
      costs.filter((o) => o.interval !== "monthly").reduce((sum, o) => sum + monthlyAmount(o), 0),
    );
    const costItems = costs.map(item);
    if (pot > 0)
      costItems.push({ key: POT, name: "davon aus dem Topf für jährliche Kosten", amount: -pot });
    const result = {
      title: row.title,
      month: `${text}-01`,
      income: income.map(item),
      costs: costItems,
      installments,
      livingCosts: settings.livingCosts,
      savings,
    };
    return {
      ...result,
      left:
        sumOf(result.income) -
        sumOf(result.costs) -
        sumOf(installments) -
        settings.livingCosts -
        savings,
    };
  };

  return rows.map((row) => {
    let tightest = at(row, monthOf(row.from));
    for (
      let m = stepMonth(monthOf(row.from), 1);
      monthParam(m) <= row.to.slice(0, 7);
      m = stepMonth(m, 1)
    ) {
      const next = at(row, m);
      if (next.left < tightest.left) tightest = next;
    }
    return tightest;
  });
}

/** Every item that appears in one of the budgets, in order of first appearance with the pot last, with its amount per budget. */
export function itemRows(
  list: readonly Budget[],
  part: "income" | "costs" | "installments",
): { key: string; name: string; amounts: (number | undefined)[] }[] {
  const names = new Map(list.flatMap((b) => b[part]).map((i) => [i.key, i.name]));
  const last = (key: string) => Number(key === POT);
  return [...names]
    .sort(([a], [b]) => last(a) - last(b))
    .map(([key, name]) => ({
      key,
      name,
      amounts: list.map((b) => b[part].find((i) => i.key === key)?.amount),
    }));
}
