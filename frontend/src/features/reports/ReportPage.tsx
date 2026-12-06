import { type ReactNode, useState } from "react";
import { useNavigate } from "react-router";
import { errorMessage } from "../../api/errors";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  Button,
  ErrorState,
  Icon,
  Legend,
  LoadingState,
  Meter,
  PageHeader,
  Segmented,
  Tag,
} from "../../components";
import { formatAmount, monthName, monthShort } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { SCOPE_LABEL } from "../accounts/model";
import { Drilldown } from "./Drilldown";
import { Figure } from "./OverviewPage";
import { PlannedLegend, PlannedShare, PlannedToggle } from "./Planned";
import { ReportControls } from "./ReportControls";
import {
  COST_TYPE_COLOR,
  COST_TYPE_LABEL,
  type CellRef,
  type MatrixLine,
  type ReportKind,
  REPORT_TITLE,
  type YearReport,
  biggestMain,
  cellKey,
  costTypeSplit,
  foldableMains,
  formatMatrix,
  includesPlanned,
  initialMonth,
  matrixLines,
  percent,
  periodMains,
  valueIn,
} from "./model";
import { PeriodMatrix } from "./PeriodMatrix";
import { periodLabel, periodTitle } from "./period";
import { plannedApplies, usePeriodReport, useReportParams, useYearReport } from "./useReports";

const ROUTE: Record<ReportKind, string> = { expense: ROUTES.expenses, income: ROUTES.income };

/**
 * Expenses or income of a year (FR-IE-1, FR-IE-2): the month × category matrix from 900px, one month at a time on
 * phones. Every non-empty cell opens the drill-down (FR-IE-4). Private and business stay apart (FR-ACC-5/6).
 */
export function ReportPage({ kind }: { kind: ReportKind }) {
  const { scope, year, period, years, planned, update, search } = useReportParams();
  const report = useYearReport(kind, period ? undefined : year, scope, planned);
  const periodReport = usePeriodReport(kind, period, scope);
  const wide = useMediaQuery("(min-width: 900px)");
  const navigate = useNavigate();
  const [cell, setCell] = useState<CellRef>();
  const title = REPORT_TITLE[kind];

  const header = (
    <PageHeader
      title={period ? periodTitle(kind, period) : year === undefined ? title : `${title} ${year}`}
      context={
        wide
          ? `${SCOPE_LABEL[scope]} · ${period ? "Summe je Kategorie" : "Jahresmatrix"}`
          : SCOPE_LABEL[scope]
      }
      actions={
        year !== undefined &&
        years.data && (
          <ReportControls
            year={year}
            years={years.data}
            scope={scope}
            period={period}
            onChange={update}
          />
        )
      }
    />
  );
  // Phones reach both views through one tab ("Auswertung"), so they switch here
  const kindSwitch = !wide && (
    <Segmented
      label="Art"
      colorByKind
      options={[
        { value: "expense", label: "Ausgaben" },
        { value: "income", label: "Einnahmen" },
      ]}
      value={kind}
      onChange={(next) => navigate(`${ROUTE[next]}${search}`)}
    />
  );

  if (period) {
    const failedPeriod = years.error ?? periodReport.error;
    return (
      <>
        {header}
        {kindSwitch}
        {failedPeriod ? (
          <ErrorState title={`${title} nicht geladen`}>{errorMessage(failedPeriod)}</ErrorState>
        ) : !periodReport.data ? (
          <LoadingState />
        ) : (
          <PeriodMatrix
            key={`${period.from}-${period.to}-${scope}`}
            report={periodReport.data}
            period={period}
            wide={wide}
            selected={cell}
            onCell={setCell}
          />
        )}
        <p className="text-small ff-muted app-footnote">
          Summe {periodLabel(period)} bis heute. Archivierte Kategorien erscheinen, solange sie im
          Zeitraum Buchungen haben. Umbuchungen und Saldokorrekturen sind nicht enthalten.
        </p>
        <Drilldown
          kind={kind}
          year={period.to}
          scope={scope}
          cell={cell}
          onClose={() => setCell(undefined)}
        />
      </>
    );
  }

  const failed = years.error ?? report.error;
  if (failed || !report.data || year === undefined) {
    return (
      <>
        {header}
        {kindSwitch}
        {failed ? (
          <ErrorState title={`${title} nicht geladen`}>{errorMessage(failed)}</ErrorState>
        ) : (
          <LoadingState />
        )}
      </>
    );
  }

  const toggle = plannedApplies(kind, year, scope) && (
    <PlannedToggle checked={planned} onChange={(value) => update({ planned: value })} />
  );

  return (
    <>
      {header}
      {kindSwitch}
      {wide ? (
        <>
          <YearFigures report={report.data} />
          <YearMatrix
            key={`${year}-${scope}`}
            report={report.data}
            selected={cell}
            onCell={setCell}
            plannedToggle={toggle}
          />
        </>
      ) : (
        <>
          {toggle}
          <MonthView key={`${year}-${scope}`} report={report.data} onCell={setCell} />
        </>
      )}
      {report.data.planned && <PlannedLegend />}
      <p className="text-small ff-muted app-footnote">
        {kind === "expense"
          ? "Archivierte Kategorien erscheinen, solange sie im Jahr Buchungen haben. Umbuchungen und Saldokorrekturen sind nicht enthalten."
          : "Einnahmen haben keine Kostenart. Umbuchungen und Saldokorrekturen sind nicht enthalten."}
      </p>
      <Drilldown
        kind={kind}
        year={year}
        scope={scope}
        cell={cell}
        planned={report.data.planned}
        onClose={() => setCell(undefined)}
      />
    </>
  );
}

function YearFigures({ report }: { report: YearReport }) {
  const total = (
    <Amount
      value={cents(report.total.year)}
      kind={report.kind}
      className={report.planned ? "app-planned" : undefined}
    />
  );
  if (report.kind === "expense") {
    const split = costTypeSplit(report);
    const sum = split.fixed + split.variable;
    return (
      <div className="app-figures">
        <Figure label={`Ausgaben ${report.year}`}>
          {total}
          {report.planned && <PlannedShare planned={report.planned} />}
        </Figure>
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
  const top = biggestMain(report);
  return (
    <div className="app-figures">
      <Figure label={`Einnahmen ${report.year}`}>{total}</Figure>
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

// --- desktop: the year matrix -----------------------------------------------------------------------------------------

function YearMatrix({
  report,
  selected,
  onCell,
  plannedToggle,
}: {
  report: YearReport;
  selected?: CellRef;
  onCell: (cell: CellRef) => void;
  /** "Wunschliste einrechnen" (WP-48), where it applies. */
  plannedToggle?: ReactNode;
}) {
  const [collapsed, setCollapsed] = useState<ReadonlySet<number>>(new Set());
  const lines = matrixLines(report, collapsed);
  const foldable = foldableMains(report);
  const allClosed = foldable.length > 0 && foldable.every((id) => collapsed.has(id));
  const title = REPORT_TITLE[report.kind];

  const toggle = (id: number) =>
    setCollapsed((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });

  const body = lines.filter((line) => line.type !== "total");
  const total = lines.find((line) => line.type === "total")!;

  return (
    <section className="app-mx-section" aria-labelledby="mx-title">
      <div className="app-mx-bar">
        <h2 id="mx-title" className="text-heading app-mx-bar__title">
          Monat × Kategorie
        </h2>
        <span className="text-small ff-muted">
          Beträge in €. Eine Zelle anklicken zeigt die Buchungen dahinter.
        </span>
        {plannedToggle}
        {foldable.length > 0 && (
          <Button
            variant="ghost"
            className="app-mx-bar__fold"
            onClick={() => setCollapsed(allClosed ? new Set() : new Set(foldable))}
          >
            {allClosed ? "Alle aufklappen" : "Alle zuklappen"}
          </Button>
        )}
      </div>
      <div className="ff-table-wrap app-mx-wrap">
        <table className="app-mx" data-kind={report.kind}>
          <caption className="app-visually-hidden">
            {title} {report.year} nach Monat und Kategorie
          </caption>
          <thead>
            <tr>
              <th scope="col">Kategorie</th>
              {Array.from({ length: 12 }, (_, i) => (
                <th key={i} scope="col">
                  <abbr title={monthName(i + 1)}>{monthShort(i + 1)}</abbr>
                </th>
              ))}
              <th scope="col" className="app-mx__year">
                Jahr
              </th>
            </tr>
          </thead>
          <tbody>
            {body.map((line) => (
              <MatrixRow
                key={line.key}
                line={line}
                kind={report.kind}
                selected={cellKey(selected)}
                onCell={onCell}
                onToggle={toggle}
              />
            ))}
          </tbody>
          <tfoot>
            <MatrixRow
              line={total}
              kind={report.kind}
              selected={cellKey(selected)}
              onCell={onCell}
            />
          </tfoot>
        </table>
      </div>
    </section>
  );
}

function MatrixRow({
  line,
  kind,
  selected,
  onCell,
  onToggle,
}: {
  line: MatrixLine;
  kind: ReportKind;
  selected: string;
  onCell: (cell: CellRef) => void;
  onToggle?: (id: number) => void;
}) {
  const periods = [...Array.from({ length: 12 }, (_, i) => i + 1), "year" as const];
  return (
    <tr className={`app-mx__${line.type}`}>
      <th scope="row">
        <RowLabel line={line} onToggle={onToggle} />
      </th>
      {periods.map((period) => {
        const value = valueIn(line.amounts, period);
        const yearClass = period === "year" ? " app-mx__year" : "";
        if (value === 0) {
          return (
            <td key={period} className={`app-mx__empty${yearClass}`}>
              –
            </td>
          );
        }
        const cell: CellRef = { ...line.cell, month: period === "year" ? undefined : period };
        const when = period === "year" ? "ganzes Jahr" : monthName(period);
        // WP-48: the planned row and every total that includes it, in its month and the year column
        const marked =
          line.plannedMonth !== undefined && (period === "year" || period === line.plannedMonth);
        return (
          <td key={period} className={yearClass.trim() || undefined}>
            <button
              type="button"
              className={[
                "app-mx__cell",
                cellKey(cell) === selected && "is-selected",
                marked && "app-planned",
              ]
                .filter(Boolean)
                .join(" ")}
              aria-label={`${line.cell.label}, ${when}: ${formatAmount(value, kind)}${marked ? ", inkl. geplanter Wunschliste" : ""}`}
              onClick={() => onCell(cell)}
            >
              {formatMatrix(value)}
            </button>
          </td>
        );
      })}
    </tr>
  );
}

function RowLabel({ line, onToggle }: { line: MatrixLine; onToggle?: (id: number) => void }) {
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

// --- phones: one month at a time --------------------------------------------------------------------------------------

function MonthView({ report, onCell }: { report: YearReport; onCell: (cell: CellRef) => void }) {
  const planned = report.planned;
  const [period, setPeriod] = useState<number | "year">(() => initialMonth(report, new Date()));
  const [lastMonth, setLastMonth] = useState(() => initialMonth(report, new Date()));
  const [open, setOpen] = useState<ReadonlySet<number>>(new Set());
  const kind = report.kind;
  const title = REPORT_TITLE[kind];
  const month = period === "year" ? undefined : period;
  const periodText = month ? `${monthName(month)} ${report.year}` : `Jahr ${report.year}`;
  const total = valueIn(report.total, period);
  const groups = periodMains(report, period);

  const go = (next: number) => {
    setPeriod(next);
    setLastMonth(next);
  };
  const toggle = (id: number) =>
    setOpen((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });

  const split = kind === "expense" ? costTypeSplit(report, period) : undefined;

  return (
    <>
      <Segmented
        label="Zeitraum"
        options={[
          { value: "month", label: "Monat" },
          { value: "year", label: "Jahr" },
        ]}
        value={period === "year" ? "year" : "month"}
        onChange={(value) => setPeriod(value === "year" ? "year" : lastMonth)}
      />
      {month && (
        <div className="app-month-nav">
          <Button
            variant="ghost"
            className="app-month-nav__step"
            aria-label="Vormonat"
            disabled={month === 1}
            onClick={() => go(month - 1)}
          >
            ‹
          </Button>
          <h2 className="text-heading app-month-nav__title" aria-live="polite">
            {periodText}
          </h2>
          <Button
            variant="ghost"
            className="app-month-nav__step"
            aria-label="Nächster Monat"
            disabled={month === 12}
            onClick={() => go(month + 1)}
          >
            ›
          </Button>
        </div>
      )}

      <article className="ff-card">
        <div className="app-figure">
          <span className="ff-card__meta">
            {title} {month ? monthShort(month) : report.year}
          </span>
          <span className="ff-balance">
            <Amount
              value={total}
              kind={kind}
              className={includesPlanned(planned, { month }) ? "app-planned" : undefined}
            />
          </span>
          {planned && includesPlanned(planned, { month }) && <PlannedShare planned={planned} />}
        </div>
        {split && split.fixed + split.variable > 0 && (
          <div className="app-month-split">
            <Meter
              label={`Fixkosten ${percent(split.fixed, split.fixed + split.variable)} Prozent`}
              parts={[
                { label: "Fix", value: split.fixed, color: COST_TYPE_COLOR.fixed },
                { label: "Variabel", value: split.variable, color: COST_TYPE_COLOR.variable },
              ]}
            />
            <Legend
              items={[
                { label: `Fix ${formatAmount(split.fixed)}`, color: COST_TYPE_COLOR.fixed },
                {
                  label: `Variabel ${formatAmount(split.variable)}`,
                  color: COST_TYPE_COLOR.variable,
                },
              ]}
            />
          </div>
        )}
      </article>

      {total === 0 && groups.every((group) => group.mains.length === 0) ? (
        <p className="ff-muted app-card-text">
          Keine {title} im Zeitraum {periodText}.
        </p>
      ) : (
        <ul className="ff-rows app-rows" aria-label={`${title} ${periodText} nach Kategorie`}>
          {groups.map((group) => [
            group.costType && group.mains.length > 0 && (
              <li key={`g-${group.costType}`} className="ff-rows__day">
                <span>{COST_TYPE_LABEL[group.costType]}</span>
                <Amount value={group.total} />
              </li>
            ),
            ...group.mains.flatMap(({ main, value, rows }) => {
              const named = rows.some((entry) => entry.row.name !== undefined);
              const isOpen = named && open.has(main.id);
              const mainCell: CellRef = {
                mainCategoryId: main.id,
                month,
                label: main.name,
                group: group.costType,
              };
              return [
                <li key={`m-${main.id}`}>
                  <button
                    type="button"
                    className="app-mrow app-mrow--main"
                    aria-expanded={named ? isOpen : undefined}
                    onClick={() => (named ? toggle(main.id) : onCell(mainCell))}
                  >
                    <span className="app-mrow__label">{main.name}</span>
                    <Amount
                      value={value}
                      className={
                        includesPlanned(planned, { month, mainCategoryId: main.id })
                          ? "app-planned"
                          : undefined
                      }
                    />
                    <span className="app-mrow__chev" aria-hidden="true">
                      {named ? (isOpen ? "▾" : "▸") : "›"}
                    </span>
                  </button>
                </li>,
                ...(isOpen
                  ? rows.map(({ row, label, value: rowValue }) => (
                      <li key={`${row.planned ? "p" : "r"}-${row.categoryId}`}>
                        <button
                          type="button"
                          className={`app-mrow app-mrow--sub${row.planned ? " app-mrow--planned" : ""}`}
                          onClick={() =>
                            onCell({
                              categoryId: row.categoryId,
                              month,
                              label: row.planned ? label : `${main.name} › ${label}`,
                              group: group.costType,
                              planned: row.planned || undefined,
                            })
                          }
                        >
                          <span className="app-mrow__label">{label}</span>
                          <Amount
                            value={rowValue}
                            className={row.planned ? "app-planned" : undefined}
                          />
                          <span className="app-mrow__chev" aria-hidden="true">
                            ›
                          </span>
                        </button>
                      </li>
                    ))
                  : []),
              ];
            }),
          ])}
        </ul>
      )}
    </>
  );
}
