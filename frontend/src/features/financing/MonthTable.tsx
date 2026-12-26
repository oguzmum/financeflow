import { useState } from "react";
import type { FinancingSummary, RepaymentComparison, RepaymentScenarioKind } from "../../api/types";
import { Amount, Card, Field, Select } from "../../components";
import { cents } from "../../lib/money";
import { SCENARIO_LABEL, moneyAt, month } from "./repaymentPlan";

type Column = { label: string; values: number[]; strong?: boolean };

/**
 * Every month until the financing ends (WP-57), like the spreadsheet it replaces: the wealth of all scenarios side by
 * side, or one scenario with its accounts. Debts are left out: it starts at what is there today. `end` is the index of the last month shown.
 */
export function MonthTable({
  result,
  financing,
  name,
  end,
}: {
  result: RepaymentComparison;
  financing: FinancingSummary;
  name: (id: number) => string;
  end: number | undefined;
}) {
  const [kind, setKind] = useState<RepaymentScenarioKind | "">("");
  const scenario = result.scenarios.find((s) => s.kind === kind);
  const until = end === undefined ? undefined : end + 1;
  const dates = result.scenarios[0]!.course.slice(0, until).map((p) => p.date);

  let columns: Column[];
  if (scenario) {
    const course = scenario.course.slice(0, until);
    const parts: Column[] = [
      ...result.accountIds.map((id, n) => ({
        label: name(id),
        values: course.map((p) => p.balances[n]!),
      })),
    ];
    columns = [
      { label: "Vermögen", values: course.map(moneyAt), strong: true },
      ...parts.filter((c) => c.values.some((v) => v !== 0)),
    ];
  } else {
    columns = result.scenarios.map((s) => ({
      label: SCENARIO_LABEL[s.kind],
      values: s.course.slice(0, until).map(moneyAt),
    }));
  }

  return (
    <Card title="Monat für Monat">
      <div className="app-rp-month-select">
        <Field label="Anzeigen">
          {(control) => (
            <Select
              {...control}
              value={kind}
              onChange={(event) => setKind(event.target.value as RepaymentScenarioKind | "")}
            >
              <option value="">Vermögen aller Szenarien</option>
              {result.scenarios.map((s) => (
                <option key={s.kind} value={s.kind}>
                  {SCENARIO_LABEL[s.kind]}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>
      {/* scrolls in both directions, so it needs to be reachable by keyboard */}
      <div
        className="ff-table-wrap app-rp-months"
        tabIndex={0}
        role="region"
        aria-label="Monatstabelle"
      >
        <table className="ff-table" aria-label="Monat für Monat">
          <thead>
            <tr>
              <th>Monat</th>
              {columns.map((c) => (
                <th key={c.label} className="num">
                  {c.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {dates.map((date, n) => (
              <tr
                key={date}
                className={n > 0 && date.slice(5, 7) === "12" ? "app-rp-year-end" : undefined}
              >
                <th scope="row">{n === 0 ? "Heute" : month(date)}</th>
                {columns.map((c) => (
                  <td key={c.label} className={c.strong ? "num text-body-strong" : "num"}>
                    <Amount value={cents(c.values[n]!)} />
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-small ff-muted app-hint">
        Stand jeweils am Monatsende
        {end !== undefined && `, bis ${financing.name} im ${month(dates.at(-1)!)} endet`}. Nur dein
        Geld auf Konten und in Depots, ohne Schulden. Zahlst du eine Sondertilgung oder die
        Schlussrate, sinkt es in dem Monat.
      </p>
      {end !== undefined &&
        result.scenarios
          .filter((s) => s.newLoan > 0)
          .map((s) => (
            <p key={s.kind} className="text-small ff-muted app-hint">
              Bei „{SCENARIO_LABEL[s.kind]}“ musst du danach noch{" "}
              <Amount value={cents(s.newLoan)} kind="transfer" /> weiterfinanzieren. Das ist hier
              nicht abgezogen.
            </p>
          ))}
    </Card>
  );
}
