import type { ActiveRepaymentPlan, FinancingSummary, RepaymentScenario } from "../../api/types";
import { Button, Sheet } from "../../components";
import { planChanges } from "./activePlan";
import { SCENARIO_LABEL } from "./repaymentPlan";

/** Before a scenario is put in force: what changes everywhere else (WP-59). */
export function ActivateSheet({
  scenario,
  active,
  financing,
  pending,
  onConfirm,
  onClose,
}: {
  scenario: RepaymentScenario | undefined;
  active: ActiveRepaymentPlan | undefined;
  financing: FinancingSummary;
  pending: boolean;
  onConfirm: () => void;
  onClose: () => void;
}) {
  const rows = scenario ? planChanges(active, scenario, financing) : [];
  return (
    <Sheet
      open={scenario !== undefined}
      onClose={onClose}
      title={scenario ? `„${SCENARIO_LABEL[scenario.kind]}“ aktivieren?` : ""}
    >
      <p className="app-hint">
        Gilt danach überall: bei den Finanzierungen, in der Monatsansicht der Daueraufträge und in
        der Prognose.
      </p>
      <div className="ff-table-wrap">
        <table className="ff-table" aria-label="Das ändert sich">
          <thead>
            <tr>
              <th>Das ändert sich</th>
              <th className="num">Bisher</th>
              <th className="num">Danach</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.label} className={row.before === row.after ? "ff-muted" : undefined}>
                <td>{row.label}</td>
                <td className="num">{row.before}</td>
                <td className={row.before === row.after ? "num" : "num text-body-strong"}>
                  {row.before === row.after ? "gleich" : row.after}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-small ff-muted app-hint">
        Trägt die Sondertilgungen ein, ohne Gebühr. Daueraufträge bei der Bank stellst du selbst um.
      </p>
      <div className="app-form__actions-end">
        <Button variant="ghost" onClick={onClose}>
          Abbrechen
        </Button>
        <Button variant="primary" disabled={pending} onClick={onConfirm}>
          Jetzt aktivieren
        </Button>
      </div>
    </Sheet>
  );
}
