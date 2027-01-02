import { type ReactNode, useState } from "react";
import { useSearchParams } from "react-router";
import { errorMessage } from "../../api/errors";
import { useCategories } from "../../api/queries";
import type { CostType, Scope } from "../../api/types";
import { useCapture } from "../../app/capture";
import { useCaptureEnabled } from "../../app/systemInfo";
import { ROUTES } from "../../app/navigation";
import {
  Amount,
  Button,
  ButtonLink,
  Card,
  EmptyState,
  ErrorState,
  Field,
  Icon,
  Legend,
  LoadingState,
  Meter,
  PageHeader,
  Segmented,
  Select,
  Tag,
} from "../../components";
import { formatAmount, monthShort } from "../../lib/format";
import { cents } from "../../lib/money";
import { useMediaQuery } from "../../lib/useMediaQuery";
import { SCOPE_LABEL } from "../accounts/model";
import { Drilldown } from "../reports/Drilldown";
import { ReportControls } from "../reports/ReportControls";
import {
  COST_TYPE_COLOR,
  COST_TYPE_LABEL,
  type CellRef,
  REPORT_TITLE,
  type ReportKind,
} from "../reports/model";
import {
  type Period,
  type PeriodLine,
  type PeriodReport,
  type PeriodStatistics,
  monthBasis,
  periodCell,
  periodLabel,
  periodLines,
} from "../reports/period";
import { usePeriodReport, usePeriodStatistics, useReportParams } from "../reports/useReports";
import { existingChoice } from "../categories/restructuring";
import { TrendBars, YearLines } from "./charts";
import {
  COST_TYPE_SHORT,
  type ComparisonLine,
  type ComparisonValues,
  KIND_PARAM,
  type SavingsRateYear,
  TREND_RANGES,
  type TrendMonth,
  type TrendRange,
  type YearStatistics,
  changeTone,
  comparisonRows,
  dayMonth,
  foldShares,
  formatChange,
  formatPercent,
  formatPoints,
  latestMovingAverage,
  parseKind,
  rateLabel,
  trendChoices,
  trendTarget,
  yearLabel,
} from "./model";
import { useSavingsRates, useTrend, useYearStatistics } from "./useStatistics";

/** A drill-down request: the cell of the WP-31 drill-down and the year it belongs to. */
type Target = { year: number; cell: CellRef };

/**
 * Statistics (WP-44, FR-IE-6): key figures, Y against Y−1, shares, trend per category and the savings rate per year,
 * all computed from the bookings. Every amount that stands for a (category, period) opens the WP-31 drill-down.
 */
export function StatisticsPage() {
  const { scope, year, period, years, update } = useReportParams();
  const [params, setParams] = useSearchParams();
  const kind = parseKind(params.get("art"));
  const hasData = (years.data?.length ?? 0) > 0;
  // The current year can be picked before its first booking; the API has no statistics for it then
  const emptyYear =
    hasData && !period && year !== undefined && !years.data?.includes(year) ? year : undefined;
  const stats = useYearStatistics(
    kind,
    scope,
    hasData && !period && emptyYear === undefined ? year : undefined,
  );
  const [target, setTarget] = useState<Target>();

  const setKind = (next: ReportKind) => {
    const query = new URLSearchParams(params);
    query.set("art", KIND_PARAM[next]);
    setParams(query, { replace: true });
  };

  const header = (
    <PageHeader
      title="Statistik"
      context="Trends, Vorjahresvergleich, Anteile und Durchschnitte"
      actions={
        <>
          <Segmented
            label="Art"
            className="app-scope"
            colorByKind
            options={[
              { value: "expense", label: "Ausgaben" },
              { value: "income", label: "Einnahmen" },
            ]}
            value={kind}
            onChange={setKind}
          />
          {year !== undefined && years.data && (
            <ReportControls
              year={year}
              years={years.data}
              scope={scope}
              period={period}
              onChange={update}
            />
          )}
        </>
      }
    />
  );

  const failed = years.error ?? stats.error;
  if (failed) {
    return (
      <>
        {header}
        <ErrorState title="Statistik nicht geladen">{errorMessage(failed)}</ErrorState>
      </>
    );
  }
  if (years.data && (!hasData || emptyYear !== undefined)) {
    return (
      <>
        {header}
        <NoData scope={scope} year={emptyYear} />
      </>
    );
  }
  if (period) {
    return (
      <>
        {header}
        <PeriodView
          key={`${kind}-${scope}-${period.from}-${period.to}`}
          kind={kind}
          scope={scope}
          period={period}
        />
      </>
    );
  }
  if (!stats.data || year === undefined) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }

  const data = stats.data;
  return (
    <>
      {header}
      <KeyFigures stats={data} />
      <Comparison key={`${kind}-${scope}-${year}`} stats={data} onCell={setTarget} />
      <Shares
        shares={data.shares}
        kind={kind}
        period={yearLabel(data)}
        short={String(data.year)}
        onShare={(share) =>
          setTarget({
            year: data.year,
            cell: {
              mainCategoryId: share.id,
              label: share.name,
              group: share.costType,
              until: data.current ? data.cutoff : undefined,
            },
          })
        }
      />
      <Trend key={`${kind}-${scope}`} kind={kind} scope={scope} onCell={setTarget} />
      <SavingsRates scope={scope} />
      <p className="text-small ff-muted app-footnote">
        Berechnet aus den Buchungen. Umbuchungen und Saldokorrekturen zählen nicht, Buchungen nach
        heute auch nicht.
      </p>
      <Drilldown
        kind={kind}
        year={target?.year ?? year}
        scope={scope}
        cell={target?.cell}
        onClose={() => setTarget(undefined)}
      />
    </>
  );
}

function NoData({ scope, year }: { scope: Scope; year?: number }) {
  const { openCapture } = useCapture();
  const capture = useCaptureEnabled();
  return (
    <EmptyState
      title={`Noch keine Einnahmen oder Ausgaben${year ? ` in ${year}` : ""} (${SCOPE_LABEL[scope].toLowerCase()}).`}
      action={
        capture ? (
          <div className="app-actions">
            <Button variant="primary" onClick={openCapture}>
              Buchung erfassen
            </Button>
            <ButtonLink to={ROUTES.import}>Zum Import</ButtonLink>
          </div>
        ) : (
          <ButtonLink to={ROUTES.import} variant="primary">
            Zum Import
          </ButtonLink>
        )
      }
    >
      Sobald es Buchungen gibt, erscheinen hier Vergleiche, Anteile und Trends.
    </EmptyState>
  );
}

// --- small pieces -----------------------------------------------------------------------------------------------------

/** A change in euros, signed, colored by whether it is good or bad for the kind. */
function Change({ value, kind }: { value: number; kind: ReportKind }) {
  return (
    <span className={`ff-amount ff-amount--${changeTone(kind, value)}`}>
      {formatChange(cents(value))}
    </span>
  );
}

/** Δ % of a comparison row: "neu" when Y−1 is 0, "–" when nothing changed and nothing was there. */
function ChangePercent({ values, kind }: { values: ComparisonValues; kind: ReportKind }) {
  if (values.changePercent === undefined) {
    return values.current === 0 ? <span className="ff-muted">–</span> : <Tag>neu</Tag>;
  }
  return (
    <span className={`ff-amount ff-amount--${changeTone(kind, values.change)}`}>
      {formatPercent(values.changePercent, true)}
    </span>
  );
}

/** An amount that opens the drill-down; zero shows "–" and opens nothing. */
function CellButton({
  value,
  label,
  onClick,
}: {
  value: number;
  label: string;
  onClick: () => void;
}) {
  if (value === 0) return <span className="ff-muted">–</span>;
  return (
    <button
      type="button"
      className="app-stat-cell"
      aria-label={`${label}: ${formatAmount(cents(value))}`}
      onClick={onClick}
    >
      <Amount value={cents(value)} />
    </button>
  );
}

// --- a period (WP-54) -------------------------------------------------------------------------------------------------

/**
 * Statistics of a period: key figures over its full months, the years compared per category, shares, the trend and
 * the year totals with a row over the whole period (Q24, F5).
 */
function PeriodView({ kind, scope, period }: { kind: ReportKind; scope: Scope; period: Period }) {
  const stats = usePeriodStatistics(period, scope);
  const report = usePeriodReport(kind, period, scope);
  const [target, setTarget] = useState<Target>();
  const failed = stats.error ?? report.error;
  if (failed) {
    return <ErrorState title="Statistik nicht geladen">{errorMessage(failed)}</ErrorState>;
  }
  if (!stats.data || !report.data) return <LoadingState />;
  const label = periodLabel(period);
  const shares = kind === "expense" ? stats.data.expenseShares : stats.data.incomeShares;
  return (
    <>
      <PeriodKeyFigures stats={stats.data} kind={kind} label={label} />
      <YearsByCategory report={report.data} period={period} onCell={setTarget} />
      <Shares
        shares={shares}
        kind={kind}
        period={label}
        onShare={(share) =>
          setTarget({
            year: period.to,
            cell: periodCell(
              { cell: { mainCategoryId: share.id, label: share.name, group: share.costType } },
              period,
            ),
          })
        }
      />
      <Trend key={`${kind}-${scope}`} kind={kind} scope={scope} onCell={setTarget} />
      <PeriodRates stats={stats.data} label={label} />
      <p className="text-small ff-muted app-footnote">
        Berechnet aus den Buchungen. Umbuchungen und Saldokorrekturen zählen nicht, Buchungen nach
        heute auch nicht.
      </p>
      <Drilldown
        kind={kind}
        year={target?.year ?? period.to}
        scope={scope}
        cell={target?.cell}
        onClose={() => setTarget(undefined)}
      />
    </>
  );
}

function PeriodKeyFigures({
  stats,
  kind,
  label,
}: {
  stats: PeriodStatistics;
  kind: ReportKind;
  label: string;
}) {
  const basis = monthBasis(stats.months);
  const own = kind === "expense" ? stats.expense : stats.income;
  return (
    <section className="ff-card app-stat-figures" aria-label="Kennzahlen">
      <Figure label={`Ø Ausgaben / Monat ${label}`}>
        {stats.expense.average === undefined ? (
          "–"
        ) : (
          <Amount value={cents(stats.expense.average)} />
        )}
        {basis}
      </Figure>
      <Figure label={`Ø Einnahmen / Monat ${label}`}>
        {stats.income.average === undefined ? "–" : <Amount value={cents(stats.income.average)} />}
        {basis}
      </Figure>
      <Figure label={`${rateLabel(stats.scope)} ${label}`}>
        {stats.savingsRate === undefined ? "–" : formatPercent(stats.savingsRate)}
        <>
          <Amount value={cents(stats.income.sum - stats.expense.sum)} plus /> übrig
        </>
      </Figure>
      <Figure label={`${REPORT_TITLE[kind]} ${label}`}>
        <Amount value={cents(own.sum)} />
        {own.yearAverage === undefined ? (
          stats.current ? (
            `bis ${dayMonth(stats.cutoff)}`
          ) : (
            ""
          )
        ) : (
          <>
            Ø <Amount value={cents(own.yearAverage)} /> / Jahr
            {stats.current && ` · bis ${dayMonth(stats.cutoff)}`}
          </>
        )}
      </Figure>
    </section>
  );
}

/** Rows = categories, columns = the years of the period and its sum (F5); every amount opens its bookings. */
function YearsByCategory({
  report,
  period,
  onCell,
}: {
  report: PeriodReport;
  period: Period;
  onCell: (t: Target) => void;
}) {
  const wide = useMediaQuery("(min-width: 900px)");
  const [open, setOpen] = useState<ReadonlySet<number>>(new Set());
  const title = REPORT_TITLE[report.kind];
  const label = periodLabel(period);
  const lines = periodLines(report, open);
  const toggle = (id: number) =>
    setOpen((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  const drill = (line: PeriodLine, year?: number) =>
    onCell({ year: year ?? period.to, cell: periodCell(line, period, year) });
  const current = new Date().getFullYear();

  return (
    <Card className="app-stat-card" title="Jahre im Vergleich" meta={`${title} je Kategorie`}>
      {wide ? (
        <div className="ff-table-wrap">
          <table className="ff-table app-stat-table app-stat-years-table">
            <caption className="app-visually-hidden">
              {title} {label} nach Kategorie und Jahr
            </caption>
            <thead>
              <tr>
                <th scope="col">Kategorie</th>
                {report.years.map((year) => (
                  <th key={year} scope="col" className="num">
                    {year}
                    {year === current && " *"}
                  </th>
                ))}
                <th scope="col" className="num">
                  Summe
                </th>
              </tr>
            </thead>
            <tbody>
              {lines.map((line) => (
                <tr key={line.key} className={`app-stat-row--${line.type}`}>
                  <th scope="row" className="app-th-plain">
                    <PeriodLabel line={line} onToggle={toggle} />
                  </th>
                  {report.years.map((year, index) => (
                    <td key={year} className="num">
                      <CellButton
                        value={line.amounts.years[index] ?? 0}
                        label={`${line.cell.label}, ${year}`}
                        onClick={() => drill(line, year)}
                      />
                    </td>
                  ))}
                  <td className="num text-body-strong">
                    <CellButton
                      value={line.amounts.sum}
                      label={`${line.cell.label}, ${label}`}
                      onClick={() => drill(line)}
                    />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <ul className="ff-rows app-rows" aria-label={`${title} ${label} nach Kategorie`}>
          <li className="ff-rows__day">
            <span>Kategorie</span>
            <span>Summe</span>
          </li>
          {lines
            .filter((line) => line.amounts.sum !== 0)
            .map((line) => (
              <li key={line.key}>
                <button
                  type="button"
                  className={`app-mrow app-stat-mrow app-stat-mrow--${line.type}`}
                  aria-expanded={line.open}
                  onClick={() =>
                    line.open !== undefined && line.cell.mainCategoryId !== undefined
                      ? toggle(line.cell.mainCategoryId)
                      : drill(line)
                  }
                >
                  <span className="app-mrow__label">{line.label}</span>
                  <Amount value={cents(line.amounts.sum)} />
                  <span className="app-mrow__chev" aria-hidden="true">
                    {line.open === undefined ? "›" : line.open ? "▾" : "▸"}
                  </span>
                </button>
              </li>
            ))}
        </ul>
      )}
      <p className="text-small ff-muted app-footnote">
        {report.years.includes(current) && `* ${current} bis ${dayMonth(report.cutoff)}. `}
        {wide
          ? "Jeder Betrag öffnet die Buchungen dahinter."
          : "Ein Betrag öffnet die Buchungen dahinter; die Jahre einzeln zeigt die breite Ansicht."}
      </p>
    </Card>
  );
}

function PeriodLabel({ line, onToggle }: { line: PeriodLine; onToggle: (id: number) => void }) {
  const archived = line.archived && <Tag>archiviert</Tag>;
  if (line.type === "main" && line.open !== undefined && line.cell.mainCategoryId !== undefined) {
    const id = line.cell.mainCategoryId;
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
    <span className={`app-mx__label app-stat-label--${line.type}`}>
      <span className="app-mx__text">{line.label}</span>
      {archived}
    </span>
  );
}

/** Income, expenses, result and rate per year of the period, newest first, and over the whole period. */
function PeriodRates({ stats, label }: { stats: PeriodStatistics; label: string }) {
  const rate = rateLabel(stats.scope);
  return (
    <Card className="app-stat-card" title={`${rate} je Jahr`} meta={label}>
      <div className="ff-table-wrap">
        <table className="ff-table">
          <caption className="app-visually-hidden">
            {rate} je Jahr {label}
          </caption>
          <thead>
            <tr>
              <th scope="col">Jahr</th>
              <th scope="col" className="num">
                Einnahmen
              </th>
              <th scope="col" className="num">
                Ausgaben
              </th>
              <th scope="col" className="num">
                Übrig
              </th>
              <th scope="col" className="num">
                {rate}
              </th>
            </tr>
          </thead>
          <tbody>
            {[...stats.years].reverse().map((row) => (
              <RateRow key={row.year} row={row} />
            ))}
          </tbody>
          <tfoot>
            <tr>
              <th scope="row" className="app-th-plain">
                <span className="text-body-strong">{label}</span>
              </th>
              <td className="num">
                <Amount value={cents(stats.income.sum)} />
              </td>
              <td className="num">
                <Amount value={cents(stats.expense.sum)} />
              </td>
              <td className="num">
                <Amount value={cents(stats.income.sum - stats.expense.sum)} plus />
              </td>
              <td className="num text-body-strong">
                {stats.savingsRate === undefined ? "–" : formatPercent(stats.savingsRate)}
              </td>
            </tr>
          </tfoot>
        </table>
      </div>
      <p className="text-small ff-muted app-footnote">
        {rate} = (Einnahmen − Ausgaben) ÷ Einnahmen, die letzte Zeile über den ganzen Zeitraum.
      </p>
    </Card>
  );
}

// --- key figures ------------------------------------------------------------------------------------------------------

function KeyFigures({ stats }: { stats: YearStatistics }) {
  const k = stats.keyFigures;
  const basis =
    k.months === 0
      ? "noch kein voller Monat"
      : stats.current
        ? `aus ${k.months} vollen Monaten`
        : k.months < 12
          ? `aus ${k.months} Monaten`
          : "aus 12 Monaten";
  const previous = stats.year - 1;
  const versus = (change: ReactNode) =>
    stats.hasPrevious ? (
      <>
        {change} ggü. {previous}
      </>
    ) : (
      "kein Vorjahr"
    );
  const own = stats.kind === "expense" ? k.expense : k.income;
  return (
    <section className="ff-card app-stat-figures" aria-label="Kennzahlen">
      <Figure label={`Ø Ausgaben / Monat ${stats.year}`}>
        {k.expense.average === undefined ? "–" : <Amount value={cents(k.expense.average)} />}
        <>
          {basis}
          {k.expense.averageChange !== undefined && (
            <> · {versus(<Change value={k.expense.averageChange} kind="expense" />)}</>
          )}
        </>
      </Figure>
      <Figure label={`Ø Einnahmen / Monat ${stats.year}`}>
        {k.income.average === undefined ? "–" : <Amount value={cents(k.income.average)} />}
        <>
          {basis}
          {k.income.averageChange !== undefined && (
            <> · {versus(<Change value={k.income.averageChange} kind="income" />)}</>
          )}
        </>
      </Figure>
      <Figure label={`${rateLabel(stats.scope)} ${stats.year}`}>
        {k.savingsRate === undefined ? "–" : formatPercent(k.savingsRate)}
        <>
          <Amount value={cents(k.income.sum - k.expense.sum)} plus /> übrig
          {k.savingsRateChange !== undefined && (
            <>
              {" "}
              ·{" "}
              {versus(
                <span
                  className={`ff-amount ff-amount--${changeTone("income", k.savingsRateChange)}`}
                >
                  {formatPoints(k.savingsRateChange)}
                </span>,
              )}
            </>
          )}
        </>
      </Figure>
      <Figure label={`${REPORT_TITLE[stats.kind]} ${yearLabel(stats)}`}>
        <Amount value={cents(own.sum)} />
        {stats.hasPrevious ? (
          <>
            {previous} komplett: <Amount value={cents(own.previousSum)} />
          </>
        ) : (
          "kein Vorjahr"
        )}
      </Figure>
    </section>
  );
}

function Figure({ label, children }: { label: string; children: [ReactNode, ReactNode] }) {
  const [value, note] = children;
  return (
    <div className="app-stat-figure">
      <div className="text-label ff-muted">{label}</div>
      <div className="ff-balance">{value}</div>
      <div className="text-small ff-muted">{note}</div>
    </div>
  );
}

// --- year comparison --------------------------------------------------------------------------------------------------

function Comparison({ stats, onCell }: { stats: YearStatistics; onCell: (t: Target) => void }) {
  const wide = useMediaQuery("(min-width: 900px)");
  const [open, setOpen] = useState<ReadonlySet<number>>(new Set());
  const previous = stats.year - 1;
  const title = REPORT_TITLE[stats.kind];
  const toggle = (id: number) =>
    setOpen((current) => {
      const next = new Set(current);
      if (!next.delete(id)) next.add(id);
      return next;
    });

  /** The drill-down of a row in Y (cut off at today for the running year) or in Y−1. */
  const drill = (base: Omit<CellRef, "label">, label: string, inPrevious: boolean) =>
    onCell({
      year: inPrevious ? previous : stats.year,
      cell: {
        ...base,
        label,
        until: !inPrevious && stats.current ? stats.cutoff : undefined,
      },
    });

  const rows = comparisonRows(stats, open);

  return (
    <Card
      className="app-stat-card"
      title={`${stats.year} gegen ${previous}`}
      meta={
        <Legend
          items={[
            { label: String(stats.year), color: "var(--accent)" },
            { label: `${previous} (gestrichelt)`, color: "var(--ink-muted)" },
          ]}
        />
      }
    >
      {stats.current && (
        <p className="text-small app-stat-hint">
          <Tag>laufend</Tag> {stats.year} bis {dayMonth(stats.cutoff)} gegen {previous} komplett.
          Die Summen sind deshalb noch nicht vergleichbar, die Ø-Werte oben schon.
        </p>
      )}
      {!stats.hasPrevious && (
        <p className="text-small app-stat-hint">
          <Tag>kein Vorjahr</Tag> {previous} hat keine Buchungen in diesem Bereich.
        </p>
      )}
      <YearLines
        current={stats.monthly.current}
        previous={stats.monthly.previous}
        year={stats.year}
        label={`${title} pro Monat ${stats.year} und ${previous}`}
      />
      {wide ? (
        <div className="ff-table-wrap">
          <table className="ff-table app-stat-table">
            <caption className="app-visually-hidden">
              {title} {stats.year} gegen {previous} nach Kategorie
            </caption>
            <thead>
              <tr>
                <th scope="col">Kategorie</th>
                <th scope="col" className="num">
                  {yearLabel(stats)}
                </th>
                <th scope="col" className="num">
                  {previous}
                </th>
                <th scope="col" className="num">
                  Veränderung
                </th>
                <th scope="col" className="num">
                  in %
                </th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => (
                <tr key={row.key} className={`app-stat-row--${row.type}`}>
                  <th scope="row" className="app-th-plain">
                    <RowLabel row={row} onToggle={toggle} />
                  </th>
                  <td className="num">
                    <CellButton
                      value={row.values.current}
                      label={`${row.cell.label}, ${yearLabel(stats)}`}
                      onClick={() => drill(row.cell, row.cell.label, false)}
                    />
                  </td>
                  <td className="num">
                    {stats.hasPrevious ? (
                      <CellButton
                        value={row.values.previous}
                        label={`${row.cell.label}, ${previous}`}
                        onClick={() => drill(row.cell, row.cell.label, true)}
                      />
                    ) : (
                      <span className="ff-muted">–</span>
                    )}
                  </td>
                  <td className="num">
                    {stats.hasPrevious ? (
                      <Change value={row.values.change} kind={stats.kind} />
                    ) : (
                      <span className="ff-muted">–</span>
                    )}
                  </td>
                  <td className="num">
                    {stats.hasPrevious ? (
                      <ChangePercent values={row.values} kind={stats.kind} />
                    ) : (
                      <span className="ff-muted">–</span>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <ul className="ff-rows app-rows" aria-label={`${title} ${stats.year} gegen ${previous}`}>
          <li className="ff-rows__day">
            <span>Kategorie · {stats.year}</span>
            <span>Veränderung</span>
          </li>
          {rows.map((row) => (
            <li key={row.key}>
              <button
                type="button"
                className={`app-mrow app-stat-mrow app-stat-mrow--${row.type}`}
                aria-expanded={row.open}
                onClick={() =>
                  row.open !== undefined && row.mainId !== undefined
                    ? toggle(row.mainId)
                    : drill(row.cell, row.cell.label, false)
                }
              >
                <span className="app-mrow__label">
                  {row.label}
                  {row.values.changePercent === undefined &&
                    row.values.current !== 0 &&
                    stats.hasPrevious && <Tag>neu</Tag>}
                </span>
                <Amount value={cents(row.values.current)} />
                {stats.hasPrevious ? (
                  <Change value={row.values.change} kind={stats.kind} />
                ) : (
                  <span className="ff-muted">–</span>
                )}
                <span className="app-mrow__chev" aria-hidden="true">
                  {row.open === undefined ? "›" : row.open ? "▾" : "▸"}
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
      <p className="text-small ff-muted app-footnote">
        Sortiert nach der größten Veränderung.{" "}
        {stats.kind === "expense"
          ? "Weniger Ausgaben in Grün, mehr in Rot"
          : "Mehr Einnahmen in Grün, weniger in Rot"}
        , immer mit Vorzeichen. Jeder Betrag öffnet die Buchungen dahinter.
      </p>
    </Card>
  );
}

function RowLabel({ row, onToggle }: { row: ComparisonLine; onToggle: (id: number) => void }) {
  const tags = (
    <>
      {row.costType && <Tag>{COST_TYPE_SHORT[row.costType]}</Tag>}
      {row.archived && <Tag>archiviert</Tag>}
    </>
  );
  if (row.type === "main" && row.open !== undefined && row.mainId !== undefined) {
    const id = row.mainId;
    return (
      <span className="app-mx__label">
        <button
          type="button"
          className="app-mx__toggle"
          aria-expanded={row.open}
          onClick={() => onToggle(id)}
        >
          <Icon name="chevron" className={row.open ? "is-open" : undefined} />
          {row.label}
        </button>
        {tags}
      </span>
    );
  }
  return (
    <span className={`app-mx__label app-stat-label--${row.type}`}>
      <span className="app-mx__text">{row.label}</span>
      {tags}
    </span>
  );
}

// --- shares -----------------------------------------------------------------------------------------------------------

type ShareList = YearStatistics["shares"];

function Shares({
  shares,
  kind,
  period,
  short = period,
  onShare,
}: {
  shares: ShareList;
  kind: ReportKind;
  /** In the title: "2026 bis 18.11." or "Gesamt 2019–2026" */
  period: string;
  /** In the list name and the empty text: "2026"; the title's period if absent. */
  short?: string;
  onShare: (share: ShareList["mains"][number]) => void;
}) {
  const [showRest, setShowRest] = useState(false);
  const { shown, rest, restAmount, restPercent } = foldShares(shares.mains);
  const total = shares.total;
  const largest = Math.max(...shares.mains.map((share) => share.percent), 0);
  const width = (percent: number) => (largest > 0 ? `${(percent / largest) * 100}%` : "0%");
  const color = (costType: CostType | undefined) =>
    costType ? COST_TYPE_COLOR[costType] : "var(--income)";

  const bar = (share: (typeof shown)[number], small = false) => (
    <li key={share.id} className={small ? "app-share app-share--rest" : "app-share"}>
      <button
        type="button"
        className="app-share__button"
        aria-label={`${share.name}: ${formatPercent(share.percent)}, ${formatAmount(cents(share.amount))}`}
        onClick={() => onShare(share)}
      >
        <span className="app-share__label">{share.name}</span>
        <span className="app-share__bar">
          <i style={{ width: width(share.percent), background: color(share.costType) }} />
        </span>
        <span className="ff-amount">{formatPercent(share.percent)}</span>
      </button>
    </li>
  );

  return (
    <Card
      className="app-stat-card"
      title={`Anteile ${period}`}
      meta={<>von {formatAmount(cents(total))}</>}
    >
      {kind === "expense" && shares.costTypes.length > 0 && total > 0 && (
        <>
          <Meter
            label={shares.costTypes
              .map((t) => `${COST_TYPE_LABEL[t.costType]} ${formatPercent(t.percent)}`)
              .join(", ")}
            parts={shares.costTypes.map((t) => ({
              label: COST_TYPE_LABEL[t.costType],
              value: t.amount,
              color: COST_TYPE_COLOR[t.costType],
            }))}
          />
          <Legend
            items={shares.costTypes.map((t) => ({
              label: `${t.costType === "fixed" ? "Fixkosten" : "Variabel"} ${formatPercent(t.percent)}`,
              color: COST_TYPE_COLOR[t.costType],
            }))}
          />
        </>
      )}
      {shares.mains.length === 0 ? (
        <p className="ff-muted app-card-text">
          Keine {REPORT_TITLE[kind]} in {short}.
        </p>
      ) : (
        <ul className="app-shares" aria-label={`Anteile ${short}`}>
          {shown.map((share) => bar(share))}
          {rest.length > 0 && (
            <li className="app-share">
              <button
                type="button"
                className="app-share__button"
                aria-expanded={showRest}
                onClick={() => setShowRest((value) => !value)}
              >
                <span className="app-share__label">
                  <Icon name="chevron" className={showRest ? "is-open" : undefined} />
                  Übrige ({rest.length})
                </span>
                <span className="app-share__bar">
                  <i
                    style={{ width: width(restPercent), background: "var(--ink-muted)" }}
                    title={formatAmount(restAmount)}
                  />
                </span>
                <span className="ff-amount">{formatPercent(restPercent)}</span>
              </button>
            </li>
          )}
          {showRest && rest.map((share) => bar(share, true))}
        </ul>
      )}
      <p className="text-small ff-muted app-footnote">
        {kind === "expense" ? "Farbe nach Kostenart wie in der Matrix. " : ""}
        Unter 2 % unter „Übrige“. Gerundet, die Summe kann 99,9 oder 100,1 % ergeben.
      </p>
    </Card>
  );
}

// --- trend ------------------------------------------------------------------------------------------------------------

function Trend({
  kind,
  scope,
  onCell,
}: {
  kind: ReportKind;
  scope: Scope;
  onCell: (t: Target) => void;
}) {
  const [chosen, setCategory] = useState("all");
  const [range, setRange] = useState<TrendRange>("5y");
  const categories = useCategories();
  // A category merged away or deleted meanwhile (WP-45) falls back to "all"
  const category = existingChoice(categories.data, chosen, "all");
  const trend = useTrend(kind, scope, category, range);
  const choices = trendChoices(categories.data, kind);
  const target = trendTarget(categories.data, kind, category);
  const barClass = kind === "expense" ? "bar-expense" : "bar-income";

  const onMonth = (month: TrendMonth) =>
    onCell({
      year: month.year,
      cell: {
        month: month.month,
        mainCategoryId: target.mainCategoryId,
        categoryId: target.categoryId,
        label: target.label,
        until: month.current ? trend.data?.cutoff : undefined,
      },
    });

  const data = trend.data;
  const moving = data && latestMovingAverage(data.months);
  return (
    <Card className="app-stat-card" title="Trend">
      <div className="app-stat-controls">
        <Field label="Kategorie" className="app-stat-category">
          {(control) => (
            <Select
              {...control}
              value={category}
              onChange={(event) => setCategory(event.target.value)}
            >
              <option value={choices.all.value}>{choices.all.label}</option>
              {choices.groups.map((group) => (
                <optgroup key={group.label} label={group.label}>
                  {group.options.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </optgroup>
              ))}
              {choices.singles.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Segmented
          label="Zeitraum"
          className="app-scope"
          options={TREND_RANGES}
          value={range}
          onChange={setRange}
        />
      </div>
      {trend.isError ? (
        <p className="ff-muted app-card-text">{errorMessage(trend.error)}</p>
      ) : !data ? (
        <p className="ff-muted app-card-text">Lädt …</p>
      ) : data.months.length === 0 ? (
        <p className="ff-muted app-card-text">Keine Buchungen in diesem Bereich.</p>
      ) : (
        <>
          <div className="app-stat-figures app-stat-figures--small">
            <TrendFigure
              label="Ø / Monat"
              value={data.summary.average}
              note={`aus ${data.summary.fullMonths} vollen Monaten`}
            />
            <TrendFigure
              label="Gleitender Ø heute"
              value={moving}
              note={moving === undefined ? "braucht 12 Monate" : "letzte 12 volle Monate"}
            />
            <TrendFigure
              label="Höchster Monat"
              value={data.summary.highest?.sum}
              note={data.summary.highest && monthLabel(data.summary.highest)}
            />
            <TrendFigure
              label="Niedrigster Monat"
              value={data.summary.lowest?.sum}
              note={data.summary.lowest && monthLabel(data.summary.lowest)}
            />
          </div>
          <TrendBars
            months={data.months}
            barClass={barClass}
            onMonth={onMonth}
            label={`${target.label} je Monat mit gleitendem 12-Monats-Durchschnitt`}
          />
          <Legend
            items={[
              {
                label: "Monatssumme",
                color: kind === "expense" ? "var(--expense)" : "var(--income)",
              },
              { label: "Gleitender 12-Monats-Ø", color: "var(--ink)" },
            ]}
          />
          {data.months.at(-1)?.current && (
            <p className="text-small ff-muted app-footnote">
              Der laufende Monat zählt bis {dayMonth(data.cutoff)} und ist nur umrandet.
            </p>
          )}
          {data.years.length > 0 && (
            <p className="text-small app-stat-years">
              <span className="ff-muted">Jahressummen:</span>
              {data.years.map((y) => (
                <span key={y.year}>
                  {y.current ? `${y.year} bis ${dayMonth(data.cutoff)}` : y.year}{" "}
                  <Amount value={cents(y.sum)} />
                </span>
              ))}
            </p>
          )}
        </>
      )}
      <p className="text-small ff-muted app-footnote">
        Der gleitende Ø nutzt auch Monate vor dem Zeitraum. Ein Klick auf einen Balken öffnet die
        Buchungen des Monats.
      </p>
    </Card>
  );
}

function monthLabel(month: TrendMonth): string {
  return `${monthShort(month.month)} ${month.year}`;
}

function TrendFigure({
  label,
  value,
  note,
}: {
  label: string;
  value: number | undefined;
  note?: string;
}) {
  return (
    <div className="app-stat-figure">
      <div className="text-label ff-muted">{label}</div>
      <div className="text-heading">
        {value === undefined ? "–" : <Amount value={cents(value)} />}
      </div>
      {note && <div className="text-small ff-muted">{note}</div>}
    </div>
  );
}

// --- savings rate -----------------------------------------------------------------------------------------------------

const SHOWN_YEARS = 5;

function SavingsRates({ scope }: { scope: Scope }) {
  const rates = useSavingsRates(scope);
  const [all, setAll] = useState(false);
  const label = rateLabel(scope);
  const rows = rates.data ?? [];
  const shown = all ? rows : rows.slice(0, SHOWN_YEARS);
  return (
    <Card className="app-stat-card" title={`${label} je Jahr`}>
      {rates.isError ? (
        <p className="ff-muted app-card-text">{errorMessage(rates.error)}</p>
      ) : rates.isPending ? (
        <p className="ff-muted app-card-text">Lädt …</p>
      ) : (
        <div className="ff-table-wrap">
          <table className="ff-table">
            <caption className="app-visually-hidden">{label} je Jahr</caption>
            <thead>
              <tr>
                <th scope="col">Jahr</th>
                <th scope="col" className="num">
                  Einnahmen
                </th>
                <th scope="col" className="num">
                  Ausgaben
                </th>
                <th scope="col" className="num">
                  Übrig
                </th>
                <th scope="col" className="num">
                  {label}
                </th>
              </tr>
            </thead>
            <tbody>
              {shown.map((row) => (
                <RateRow key={row.year} row={row} />
              ))}
            </tbody>
          </table>
        </div>
      )}
      {rows.length > SHOWN_YEARS && (
        <Button variant="ghost" className="app-card-link" onClick={() => setAll((v) => !v)}>
          {all ? "Weniger Jahre" : `Alle Jahre zeigen (ab ${rows.at(-1)!.year})`}
        </Button>
      )}
      <p className="text-small ff-muted app-footnote">
        {label} = (Einnahmen − Ausgaben) ÷ Einnahmen. Umbuchungen ins Depot sind kein Ausgeben und
        zählen hier nicht.
      </p>
    </Card>
  );
}

function RateRow({ row }: { row: SavingsRateYear }) {
  return (
    <tr>
      <th scope="row" className="app-th-plain">
        <span className="text-body-strong">{row.year}</span> {row.current && <Tag>laufend</Tag>}
      </th>
      <td className="num">
        <Amount value={cents(row.income)} />
      </td>
      <td className="num">
        <Amount value={cents(row.expense)} />
      </td>
      <td className="num">
        <Amount value={cents(row.result)} plus />
      </td>
      <td className="num text-body-strong">
        {row.rate === undefined ? "–" : formatPercent(row.rate)}
      </td>
    </tr>
  );
}
