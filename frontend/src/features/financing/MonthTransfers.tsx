import { useState } from "react";
import { Link } from "react-router";
import { errorMessage } from "../../api/errors";
import type {
  Account,
  FinancingSummary,
  RepaymentComparison,
  RepaymentScenarioKind,
  RepaymentSettings,
} from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { Amount, Card, Field, Select } from "../../components";
import { formatAmount } from "../../lib/format";
import { cents } from "../../lib/money";
import { type YearMonth, monthOf, monthParam, monthTitle } from "../standing-orders/model";
import { MonthStepper } from "../standing-orders/parts";
import { useActiveRepaymentPlan, useFinancings } from "./api";
import { isOneOff } from "./model";
import { type PlanContext, type TransferRow, monthTransfers, upToEnd } from "./transferRows";
import { SCENARIO_LABEL, warnings } from "./repaymentPlan";

const money = (value: number) => <Amount value={cents(value)} kind="transfer" />;

/** What to transfer in one month, for a scenario of the repayment plan page (WP-58). */
export function MonthTransfersCard({
  result,
  financing,
  settings,
  source,
  accounts,
  name,
  end,
  initial,
}: {
  result: RepaymentComparison;
  financing: FinancingSummary;
  settings: RepaymentSettings;
  source?: number;
  accounts: readonly Account[];
  name: (id: number) => string;
  /** Index in the course where the financing ends, if the comparison runs on. */
  end: number | undefined;
  initial: RepaymentScenarioKind;
}) {
  const [kind, setKind] = useState(initial);
  const [chosen, setChosen] = useState<YearMonth>();
  const scenario = upToEnd(
    result.scenarios.find((s) => s.kind === kind) ?? result.scenarios[0]!,
    end,
  );
  const first = scenario.months[0]?.month.slice(0, 7);
  const last = scenario.months.at(-1)?.month.slice(0, 7);
  if (!first || !last) return null;
  const wanted = chosen ? monthParam(chosen) : first;
  const text = wanted < first ? first : wanted > last ? last : wanted;

  return (
    <Card title="Das überweist du">
      <div className="app-mt-head">
        <MonthStepper
          month={monthOf(text)}
          onChange={setChosen}
          isFirst={text === first}
          isLast={text === last}
        />
        <Field label="Überweisungen für">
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
      <Transfers
        text={text}
        context={{
          scenario,
          settings,
          financing,
          source,
          name,
          today: result.transfersToday,
          annualCosts: accounts.find((a) => a.annualCostsReserve)?.id,
        }}
      />
    </Card>
  );
}

/** The same for the plan in force, in the month view of the standing orders of the account that pays (WP-58). */
export function PlannedTransfers({
  month,
  accountId,
  accounts,
}: {
  month: YearMonth;
  accountId: number;
  accounts: readonly Account[];
}) {
  const financings = useFinancings();
  const view = useActiveRepaymentPlan();
  const error = financings.error ?? view.error;
  if (error)
    return (
      <div className="app-alert" role="alert">
        Überweisungen nicht geladen: {errorMessage(error)}
      </div>
    );
  if (!financings.data || !view.data) return null;
  const { active, problem } = view.data;
  if (!active) {
    if (!financings.data.some((f) => !f.paidOff && !isOneOff(f))) return null;
    return (
      <p className="text-small ff-muted app-hint">
        {problem
          ? `Dein Tilgungsplan lässt sich nicht mehr berechnen: ${problem} Zum `
          : "Was du jeden Monat überweisen musst, steht hier, sobald ein Szenario aktiv ist: "}
        <Link to={ROUTES.repaymentPlan}>Tilgungsplan</Link>
      </p>
    );
  }
  const { plan, settings, scenario } = active;
  const financing = financings.data.find((f) => f.id === plan.financingId);
  if (!financing || settings.mainAccountId !== accountId) return null;
  const name = (id: number) => accounts.find((a) => a.id === id)?.name ?? "Konto";
  const problems = warnings(scenario, name, settings.mainAccountId);

  return (
    <>
      <Card
        title={`Das überweist du im ${monthTitle(month)}`}
        meta={<Link to={`${ROUTES.repaymentPlan}?finanzierung=${financing.id}`}>Tilgungsplan</Link>}
      >
        <Transfers
          text={monthParam(month)}
          context={{
            scenario,
            settings,
            financing,
            source: plan.choice.sourceAccountId,
            name,
            today: active.transfersToday,
            annualCosts: accounts.find((a) => a.annualCostsReserve)?.id,
          }}
        />
        {problems.length > 0 && (
          <ul className="app-rp-warnings text-small" aria-label="Hinweise zum Plan">
            {problems.map((problem) => (
              <li key={problem}>{problem}</li>
            ))}
          </ul>
        )}
      </Card>
      <p className="text-small ff-muted app-hint">
        Darunter: deine heutigen Daueraufträge, noch ohne diese Änderungen. Sondertilgungen zählen
        dort als Kosten, auch wenn das Geld von einem anderen Konto kommt.
      </p>
    </>
  );
}

function change(row: TransferRow): string {
  if (row.amount === row.before) return "gleich";
  if (row.before === 0) return "neu";
  return `vorher ${formatAmount(cents(row.before))}`;
}

function Transfers({ text, context }: { text: string; context: PlanContext }) {
  const plan = monthTransfers(context, text);
  const main = context.name(context.settings.mainAccountId);
  if (!plan)
    return (
      <p className="ff-muted app-hint">
        {text < (context.scenario.months[0]?.month.slice(0, 7) ?? "")
          ? "Für diesen Monat gibt es nichts mehr umzustellen."
          : `${context.financing.name} ist dann abbezahlt, so weit reicht der Plan nicht.`}
      </p>
    );
  return (
    <>
      <div className="ff-table-wrap" tabIndex={0} role="region" aria-label="Überweisungen">
        <table className="ff-table" aria-label="Überweisungen im Monat">
          <thead>
            <tr>
              <th>Von {main} für</th>
              <th className="num">Betrag</th>
              <th>Änderung</th>
              <th className="num">Stand am Monatsende</th>
            </tr>
          </thead>
          <tbody>
            {plan.rows.map((row) => (
              <tr key={row.key}>
                <td>
                  {row.label}
                  {row.account && <span className="text-small ff-muted"> auf {row.account}</span>}
                </td>
                <td className="num text-body-strong">{money(row.amount)}</td>
                <td className={row.amount === row.before ? "ff-muted" : undefined}>
                  {change(row)}
                </td>
                <td className="num">
                  {row.balance === undefined ? "–" : money(row.balance)}
                  {row.target ? (
                    <span className="text-small ff-muted"> von {money(row.target)}</span>
                  ) : null}
                </td>
              </tr>
            ))}
            <tr className="text-body-strong">
              <td>Zusammen</td>
              <td className="num">{money(plan.total)}</td>
              <td colSpan={2}>
                {plan.left < 0 ? "Es fehlen " : "Übrig bleiben "}
                {money(Math.abs(plan.left))}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      {plan.once.length > 0 && (
        <>
          <h3 className="text-body-strong">Einmalig in diesem Monat</h3>
          <ul className="app-mt-list" aria-label="Einmalige Überweisungen">
            {plan.once.map((sentence) => (
              <li key={sentence}>{sentence}</li>
            ))}
          </ul>
        </>
      )}
      {plan.resting.length > 0 && (
        <p className="text-small app-hint">
          Ohne Überweisung:{" "}
          {plan.resting
            .map((row) => `${row.label} ${formatAmount(cents(row.balance ?? 0))}`)
            .join(" · ")}
        </p>
      )}
      <p className="text-small ff-muted app-hint">{plan.outlook.join(" · ")}</p>
    </>
  );
}
