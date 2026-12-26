import { useState } from "react";
import { errorMessage } from "../../api/errors";
import type {
  Account,
  FinancingSummary,
  RepaymentComparison,
  RepaymentScenarioKind,
  RepaymentSettings,
} from "../../api/types";
import { Amount, Card, Field, Select } from "../../components";
import { cents } from "../../lib/money";
import { useAllOrders } from "../standing-orders/api";
import { useFinancings } from "./api";
import { type Budget, budgets, sumOf } from "./budget";
import { BudgetTable } from "./BudgetTable";
import { SCENARIO_LABEL, savingsGoals, savingsPlan } from "./repaymentPlan";

const money = (value: number) => <Amount value={cents(value)} kind="transfer" />;

/** What to set aside every month, for what and for how long (WP-57). */
export function SavingsTable({
  result,
  financing,
  settings,
  accounts,
  name,
  end,
  initial,
}: {
  result: RepaymentComparison;
  financing: FinancingSummary;
  settings: RepaymentSettings;
  accounts: readonly Account[];
  name: (id: number) => string;
  /** Index in the course where the financing ends, if the comparison runs on. */
  end: number | undefined;
  initial: RepaymentScenarioKind;
}) {
  const [kind, setKind] = useState(initial);
  const scenario = result.scenarios.find((s) => s.kind === kind) ?? result.scenarios[0]!;
  const until = end === undefined ? undefined : scenario.course[end]!.date;
  const orders = useAllOrders(true);
  const financings = useFinancings();
  const plan = savingsPlan(scenario, result.transfersToday, settings, financing.name, name, until);
  const { columns, rows } = plan;
  if (rows.length < 2) return null;
  const failed = orders.error ?? financings.error;
  const pots = new Set(accounts.filter((a) => a.annualCostsReserve).map((a) => a.id));
  const list =
    orders.data && financings.data
      ? budgets(rows, orders.data, financings.data, settings, pots)
      : undefined;
  const goals = savingsGoals(scenario, settings, financing.name, name);

  return (
    <Card title="So viel legst du jeden Monat zurück">
      <div className="app-rp-month-select">
        <Field label="Szenario">
          {(control) => (
            <Select
              {...control}
              value={scenario.kind}
              onChange={(event) => setKind(event.target.value as RepaymentScenarioKind)}
            >
              {result.scenarios.map((s) => (
                <option key={s.kind} value={s.kind}>
                  {SCENARIO_LABEL[s.kind]}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      {/* scrolls sideways on a phone, so it needs to be reachable by keyboard */}
      <div
        className="ff-table-wrap app-rp-months app-rp-savings"
        tabIndex={0}
        role="region"
        aria-label="Sparbeträge"
      >
        <table className="ff-table" aria-label="Sparbeträge pro Monat">
          <thead>
            <tr>
              <th>Zeitraum</th>
              {columns.map((c) => (
                <th key={c.key} className="num">
                  {c.label}
                </th>
              ))}
              <th className="num app-rp-total">Zusammen</th>
              {list && (
                <>
                  <th className="num">Ausgaben</th>
                  <th className="num">Raten</th>
                  <th className="num">Pauschale</th>
                  <th className="num">Bleibt übrig</th>
                </>
              )}
            </tr>
          </thead>
          <tbody>
            {rows.map((row, n) => (
              <tr key={row.title} className={n === 0 ? "app-rp-year-end" : undefined}>
                <th scope="row">{row.title}</th>
                {columns.map((c) => (
                  <td key={c.key} className="num">
                    {row.amounts[c.key] ? money(row.amounts[c.key]!) : "–"}
                  </td>
                ))}
                <td className="num text-body-strong app-rp-total">
                  {money(Object.values(row.amounts).reduce((sum, v) => sum + v, 0))}
                </td>
                {list && <BudgetCells budget={list[n]!} />}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <h3 className="text-body-strong">Wofür?</h3>
      <ul className="app-rp-goals" aria-label="Sparziele">
        {goals.map((goal) => (
          <li key={goal.label}>
            <strong>{goal.label}:</strong> {goal.text}
          </li>
        ))}
      </ul>
      <p className="text-small ff-muted app-hint">
        Alles geht von {name(settings.mainAccountId)} ab. „Heute“ sind deine jetzigen Daueraufträge.
        „Bleibt übrig“ = Einnahmen minus „Zusammen“, Ausgaben, Raten und Pauschale, jeweils im
        knappsten Monat des Zeitraums.
      </p>
      {failed && (
        <div className="app-alert" role="alert">
          {errorMessage(failed)}
        </div>
      )}
      {list && <BudgetTable list={list} plan={plan} main={name(settings.mainAccountId)} />}
    </Card>
  );
}

function BudgetCells({ budget }: { budget: Budget }) {
  return (
    <>
      <td className="num">{money(sumOf(budget.costs))}</td>
      <td className="num">{money(sumOf(budget.installments))}</td>
      <td className="num">{money(budget.livingCosts)}</td>
      <td
        className={budget.left < 0 ? "num text-body-strong app-rp-short" : "num text-body-strong"}
      >
        <Amount value={cents(budget.left)} />
      </td>
    </>
  );
}
