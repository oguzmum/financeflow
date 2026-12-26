import { Fragment, type ReactNode, useState } from "react";
import { Link } from "react-router";
import { ROUTES } from "../../app/navigation";
import { Amount, Button } from "../../components";
import { cents } from "../../lib/money";
import { type Budget, itemRows, sumOf } from "./budget";
import { type SavingsPlan, month } from "./repaymentPlan";

const money = (value: number) => <Amount value={cents(value)} kind="transfer" />;

/** Cents; with less than this left it only just fits. */
const TIGHT = 5_000;

/** Income, costs and savings side by side per period, and what is left (WP-57). */
export function BudgetTable({
  list,
  plan,
  main,
}: {
  /** One per row of the plan, today first. */
  list: readonly Budget[];
  plan: SavingsPlan;
  /** Name of the main account. */
  main: string;
}) {
  const [open, setOpen] = useState(true);
  const planned = list.slice(1); // the first one is today
  const worst = planned.reduce((a, b) => (b.left < a.left ? b : a));
  const cells = (values: (number | undefined)[]) =>
    values.map((value, n) => (
      <td key={list[n]!.title} className="num">
        {value ? value < 0 ? <Amount value={cents(value)} /> : money(value) : "–"}
      </td>
    ));
  const group = (label: string, part: "income" | "costs" | "installments") => (
    <Fragment key={part}>
      <tr className="text-body-strong">
        <th scope="row">{label}</th>
        {cells(list.map((b) => sumOf(b[part])))}
      </tr>
      {open &&
        itemRows(list, part).map((item) => (
          <ItemRow key={item.key} name={item.name}>
            {cells(item.amounts)}
          </ItemRow>
        ))}
    </Fragment>
  );

  return (
    <section aria-label="Passt das?">
      <h3 className="text-body-strong">Passt das zu deinen Daueraufträgen?</h3>
      <p className={worst.left < 0 ? "app-rp-short" : undefined}>
        <strong>
          {worst.left < 0
            ? "Nein, das ist zu viel."
            : worst.left < TIGHT
              ? "Ja, aber es ist knapp."
              : "Ja, das passt."}
        </strong>{" "}
        {worst.left < 0
          ? `Im knappsten Monat (${month(worst.month)}) fehlen auf ${main} `
          : `Auch im knappsten Monat (${month(worst.month)}) bleiben auf ${main} `}
        {money(Math.abs(worst.left))}
        {worst.left < 0 ? "." : " übrig."}
      </p>
      <div
        className="ff-table-wrap app-rp-months app-rp-budget"
        tabIndex={0}
        role="region"
        aria-label="Rechnung"
      >
        <table className="ff-table" aria-label="Rechnung pro Monat">
          <thead>
            <tr>
              <th>Pro Monat</th>
              {list.map((b, n) => (
                <th key={b.title} className="num">
                  {b.title}
                  {n > 0 && b.title !== month(b.month) && <Tightest budget={b} />}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {group("Einnahmen", "income")}
            {group("− Ausgaben", "costs")}
            {group("− Raten", "installments")}
            <tr className="text-body-strong">
              <th scope="row">− Pauschale</th>
              {cells(list.map((b) => b.livingCosts))}
            </tr>
            <tr className="text-body-strong">
              <th scope="row">− Zurücklegen zusammen</th>
              {cells(list.map((b) => b.savings))}
            </tr>
            {open &&
              plan.columns.map((c) => (
                <ItemRow key={c.key} name={c.label}>
                  {cells(plan.rows.map((row) => row.amounts[c.key]))}
                </ItemRow>
              ))}
            <tr className="text-body-strong app-rp-result">
              <th scope="row">= Bleibt übrig</th>
              {list.map((b) => (
                <td key={b.title} className={b.left < 0 ? "num app-rp-short" : "num"}>
                  <Amount value={cents(b.left)} />
                </td>
              ))}
            </tr>
          </tbody>
        </table>
      </div>
      <Button variant="ghost" aria-expanded={open} onClick={() => setOpen(!open)}>
        {open ? "Einzelne Posten ausblenden" : "Einzelne Posten zeigen"}
      </Button>
      <p className="text-small ff-muted app-hint">
        Aus deinen <Link to={ROUTES.standingOrders}>Daueraufträgen</Link> und Finanzierungen auf{" "}
        {main}, mit den heutigen Beträgen. Je Zeitraum steht hier der knappste Monat. Jährliche
        Ausgaben zählen anteilig. Was davon aus dem Topf für jährliche Kosten kommt, ist abgezogen.
      </p>
    </section>
  );
}

function ItemRow({ name, children }: { name: string; children: ReactNode }) {
  return (
    <tr className="text-small ff-muted app-rp-item">
      <th scope="row">{name}</th>
      {children}
    </tr>
  );
}

function Tightest({ budget }: { budget: Budget }) {
  return <span className="app-rp-tightest">knappster: {month(budget.month)}</span>;
}
