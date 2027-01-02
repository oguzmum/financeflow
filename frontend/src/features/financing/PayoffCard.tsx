import { Link } from "react-router";
import { useAccounts } from "../../api/queries";
import type { Financing } from "../../api/types";
import { ROUTES } from "../../app/navigation";
import { Card } from "../../components";
import { formatAmount } from "../../lib/format";
import { cents } from "../../lib/money";
import { payoffGoal, stepText } from "./activePlan";
import { useActiveRepaymentPlan } from "./api";
import { isOneOff } from "./model";
import { month } from "./repaymentPlan";

/** On the page of one financing: what the plan in force puts aside for it, and whether that is enough (WP-59). */
export function PayoffCard({ financing }: { financing: Financing }) {
  const view = useActiveRepaymentPlan();
  const accounts = useAccounts();
  const needsMoney = isOneOff(financing) || financing.balloon !== undefined;
  if (financing.paidOff || !view.data || !accounts.data) return null;
  const link = (
    <Link
      to={
        isOneOff(financing)
          ? ROUTES.repaymentPlan
          : `${ROUTES.repaymentPlan}?finanzierung=${financing.id}`
      }
    >
      Tilgungsplan
    </Link>
  );
  const { active, problem } = view.data;
  if (!active)
    return needsMoney ? (
      <Card title="So bezahlst du das">
        <p className="text-small ff-muted app-hint">
          {problem
            ? `Dein Tilgungsplan lässt sich nicht mehr berechnen: ${problem} `
            : "Wie viel du dafür jeden Monat zurücklegen musst, steht hier, sobald ein Szenario aktiv ist. "}
          Zum {link}
        </p>
      </Card>
    ) : null;
  const goal = payoffGoal(
    active,
    financing,
    (id) => accounts.data.find((a) => a.id === id)?.name ?? "Konto",
  );
  if (!goal) return null;
  return (
    <Card title="So bezahlst du das" meta={link}>
      <p className={goal.result.ok ? "text-body-strong" : "text-body-strong app-rp-short"}>
        {goal.result.text}
      </p>
      {goal.steps.length > 0 && (
        <>
          <h3 className="text-body-strong">
            Dafür zurücklegen{goal.account && ` auf ${goal.account}`}
          </h3>
          <ul className="app-mt-list" aria-label="Dafür zurücklegen">
            {goal.steps.map((step) => (
              <li key={step.from}>{stepText(step)}</li>
            ))}
          </ul>
          {goal.balance && goal.balance.amount > 0 && (
            <p className="text-small ff-muted app-hint">
              Ende {month(goal.balance.month)} liegen dafür{" "}
              {formatAmount(cents(goal.balance.amount))} bereit.
            </p>
          )}
        </>
      )}
      {goal.payments.length > 0 && (
        <>
          <h3 className="text-body-strong">Das wird fällig</h3>
          <ul className="app-mt-list" aria-label="Das wird fällig">
            {goal.payments.map((payment) => (
              <li key={payment}>{payment}</li>
            ))}
          </ul>
        </>
      )}
    </Card>
  );
}
