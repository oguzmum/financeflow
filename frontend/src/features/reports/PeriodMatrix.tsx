import { useState } from "react";
import { Amount, Button, Icon, Legend, Tag } from "../../components";
import { formatAmount } from "../../lib/format";
import { cents } from "../../lib/money";
import { Figure } from "./OverviewPage";
import {
  COST_TYPE_COLOR,
  type CellRef,
  REPORT_TITLE,
  cellKey,
  formatMatrix,
  percent,
} from "./model";
import {
  type Period,
  type PeriodLine,
  type PeriodReport,
  biggestPeriodMain,
  foldablePeriodMains,
  isEmpty,
  periodCell,
  periodCostTypes,
  periodLabel,
  periodLines,
} from "./period";

/**
 * Expenses or income of a period (WP-54, Q23): the categories of the year matrix with one sum column. Every non-empty
 * sum opens the drill-down of the whole period. Phones get the same rows as a list.
 */
export function PeriodMatrix({
  report,
  period,
  wide,
  selected,
  onCell,
}: {
  report: PeriodReport;
  period: Period;
  wide: boolean;
  selected?: CellRef;
  onCell: (cell: CellRef) => void;
}) {
  const [open, setOpen] = useState<ReadonlySet<number>>(() => new Set(foldablePeriodMains(report)));
  const foldable = foldablePeriodMains(report);
  const allClosed = foldable.length > 0 && foldable.every((id) => !open.has(id));
  const lines = periodLines(report, open);
  const title = REPORT_TITLE[report.kind];
  const label = periodLabel(period);
  const toggle = (id: number) =>
    setOpen((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  const drill = (line: PeriodLine) => onCell(periodCell(line, period));

  return (
    <>
      <PeriodFigures report={report} label={label} />
      {isEmpty(report) ? (
        <p className="ff-muted app-card-text">
          Keine {title} im Zeitraum {label}.
        </p>
      ) : wide ? (
        <section className="app-mx-section" aria-labelledby="mx-title">
          <div className="app-mx-bar">
            <h2 id="mx-title" className="text-heading app-mx-bar__title">
              Kategorie · {label}
            </h2>
            <span className="text-small ff-muted">
              Beträge in €. Eine Summe anklicken zeigt die Buchungen dahinter.
            </span>
            {foldable.length > 0 && (
              <Button
                variant="ghost"
                className="app-mx-bar__fold"
                onClick={() => setOpen(allClosed ? new Set(foldable) : new Set())}
              >
                {allClosed ? "Alle aufklappen" : "Alle zuklappen"}
              </Button>
            )}
          </div>
          <div className="ff-table-wrap app-mx-wrap">
            <table className="app-mx app-mx--period" data-kind={report.kind}>
              <caption className="app-visually-hidden">
                {title} {label} nach Kategorie
              </caption>
              <thead>
                <tr>
                  <th scope="col">Kategorie</th>
                  <th scope="col" className="app-mx__year">
                    Summe {label}
                  </th>
                </tr>
              </thead>
              <tbody>
                {lines
                  .filter((line) => line.type !== "total")
                  .map((line) => (
                    <PeriodRow
                      key={line.key}
                      line={line}
                      period={period}
                      kind={report.kind}
                      selected={cellKey(selected)}
                      onCell={drill}
                      onToggle={toggle}
                    />
                  ))}
              </tbody>
              <tfoot>
                <PeriodRow
                  line={lines.at(-1)!}
                  period={period}
                  kind={report.kind}
                  selected={cellKey(selected)}
                  onCell={drill}
                />
              </tfoot>
            </table>
          </div>
        </section>
      ) : (
        <ul className="ff-rows app-rows" aria-label={`${title} ${label} nach Kategorie`}>
          {lines
            .filter((line) => line.type !== "total")
            .map((line) =>
              line.type === "group" ? (
                <li key={line.key} className="ff-rows__day">
                  <span>{line.label}</span>
                  <Amount value={cents(line.amounts.sum)} />
                </li>
              ) : line.amounts.sum === 0 ? null : (
                <li key={line.key}>
                  <button
                    type="button"
                    className={`app-mrow app-mrow--${line.type === "main" ? "main" : "sub"}`}
                    aria-expanded={line.open}
                    onClick={() =>
                      line.open !== undefined && line.cell.mainCategoryId !== undefined
                        ? toggle(line.cell.mainCategoryId)
                        : drill(line)
                    }
                  >
                    <span className="app-mrow__label">
                      {line.label} {line.archived && <Tag>archiviert</Tag>}
                    </span>
                    <Amount value={cents(line.amounts.sum)} />
                    <span className="app-mrow__chev" aria-hidden="true">
                      {line.open === undefined ? "›" : line.open ? "▾" : "▸"}
                    </span>
                  </button>
                </li>
              ),
            )}
        </ul>
      )}
    </>
  );
}

function PeriodRow({
  line,
  period,
  kind,
  selected,
  onCell,
  onToggle,
}: {
  line: PeriodLine;
  period: Period;
  kind: PeriodReport["kind"];
  selected: string;
  onCell: (line: PeriodLine) => void;
  onToggle?: (id: number) => void;
}) {
  const value = line.amounts.sum;
  return (
    <tr className={`app-mx__${line.type}`}>
      <th scope="row">
        <PeriodRowLabel line={line} onToggle={onToggle} />
      </th>
      {value === 0 ? (
        <td className="app-mx__empty app-mx__year">–</td>
      ) : (
        <td className="app-mx__year">
          <button
            type="button"
            className={[
              "app-mx__cell",
              cellKey(periodCell(line, period)) === selected && "is-selected",
            ]
              .filter(Boolean)
              .join(" ")}
            aria-label={`${line.cell.label}, ${periodLabel(period)}: ${formatAmount(cents(value), kind)}`}
            onClick={() => onCell(line)}
          >
            {formatMatrix(value)}
          </button>
        </td>
      )}
    </tr>
  );
}

function PeriodRowLabel({ line, onToggle }: { line: PeriodLine; onToggle?: (id: number) => void }) {
  const archived = line.archived && <Tag>archiviert</Tag>;
  if (line.type === "group" && line.costType) {
    return (
      <span className="app-mx__label">
        <span className="app-dot" style={{ background: COST_TYPE_COLOR[line.costType] }} />
        {line.label}
      </span>
    );
  }
  if (line.type === "main" && line.open !== undefined && onToggle) {
    const id = line.cell.mainCategoryId!;
    return (
      <span className="app-mx__label">
        <button
          type="button"
          className="app-mx__toggle"
          aria-expanded={line.open}
          onClick={() => onToggle(id)}
        >
          <Icon name="chevron" className={line.open ? "is-open" : undefined} />
          {line.label}
        </button>
        {archived}
      </span>
    );
  }
  return (
    <span className="app-mx__label">
      <span className="app-mx__text">{line.label}</span>
      {archived}
    </span>
  );
}

function PeriodFigures({ report, label }: { report: PeriodReport; label: string }) {
  const total = <Amount value={cents(report.total.sum)} kind={report.kind} />;
  if (report.kind === "expense") {
    const split = periodCostTypes(report);
    const sum = split.fixed + split.variable;
    return (
      <div className="app-figures">
        <Figure label={`Ausgaben ${label}`}>{total}</Figure>
        {(["fixed", "variable"] as const).map((costType) => (
          <Figure
            key={costType}
            label={
              <Legend
                items={[
                  {
                    label: `${costType === "fixed" ? "Fixkosten" : "Variabel"} · ${percent(split[costType], sum)} %`,
                    color: COST_TYPE_COLOR[costType],
                  },
                ]}
              />
            }
          >
            <Amount value={split[costType]} />
          </Figure>
        ))}
      </div>
    );
  }
  const top = biggestPeriodMain(report);
  return (
    <div className="app-figures">
      <Figure label={`Einnahmen ${label}`}>{total}</Figure>
      {top && (
        <>
          <Figure label={top.name}>
            <Amount value={top.value} />
          </Figure>
          <Figure label="Übrige Einnahmen">
            <Amount value={top.rest} />
          </Figure>
        </>
      )}
    </div>
  );
}
