import type { ReactNode } from "react";
import { errorMessage } from "../../api/errors";
import { useAccounts } from "../../api/queries";
import type { Account, Scope } from "../../api/types";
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
  Legend,
  LoadingState,
  Meter,
  PageHeader,
  Tag,
} from "../../components";
import { formatDate, monthName, todayIso } from "../../lib/format";
import { type Cents, cents } from "../../lib/money";
import { formatPercent, rateLabel } from "../statistics/model";
import { SCOPE_LABEL, cardBalance, overview } from "../accounts/model";
import { MonthChart, YearChart } from "./MonthChart";
import { PlannedLegend, PlannedShare, PlannedToggle } from "./Planned";
import { ReportControls } from "./ReportControls";
import { COST_TYPE_LABEL, type YearReport, costTypeSplit, monthResults, percent } from "./model";
import {
  type Period,
  type PeriodStatistics,
  type YearResult,
  monthBasis,
  periodLabel,
  yearResults,
} from "./period";
import { plannedApplies, usePeriodStatistics, useReportParams, useYearReport } from "./useReports";

/**
 * Overview (WP-18, MVP version): income, expenses and result per month for the chosen year and scope, as cards, chart
 * and month table; account balances and the fixed/variable split beside. With the business scope this is the business
 * view of FR-ACC-6.
 */
export function OverviewPage() {
  const { scope, year, period, years, planned, update, search } = useReportParams();
  const income = useYearReport("income", period ? undefined : year, scope);
  const expense = useYearReport("expense", period ? undefined : year, scope, planned);
  const scopeLabel = SCOPE_LABEL[scope];

  const header = (
    <PageHeader
      title="Übersicht"
      context={
        period
          ? `${scopeLabel} · ${periodLabel(period)}`
          : year === undefined
            ? scopeLabel
            : `${scopeLabel} · ${year}`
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

  if (period) {
    return (
      <>
        {header}
        {years.data?.length === 0 && <NoData scope={scope} />}
        <PeriodOverview period={period} scope={scope} search={search} />
      </>
    );
  }

  const failed = years.error ?? income.error ?? expense.error;
  if (failed) {
    return (
      <>
        {header}
        <ErrorState title="Übersicht nicht geladen">{errorMessage(failed)}</ErrorState>
      </>
    );
  }
  if (!income.data || !expense.data || year === undefined) {
    return (
      <>
        {header}
        <LoadingState />
      </>
    );
  }

  return (
    <>
      {header}
      {years.data?.length === 0 && <NoData scope={scope} />}
      <div className="app-split">
        <div className="app-split__main">
          {plannedApplies("expense", year, scope) && (
            <PlannedToggle checked={planned} onChange={(value) => update({ planned: value })} />
          )}
          <YearFigures year={year} income={income.data} expense={expense.data} />
          <Card
            title="Einnahmen und Ausgaben pro Monat"
            meta={`${year}, ${scopeLabel.toLowerCase()}`}
          >
            <Legend
              items={[
                { label: "Einnahmen", color: "var(--income)" },
                { label: "Ausgaben", color: "var(--expense)" },
                ...(expense.data.planned
                  ? [{ label: "Wunschliste geplant", color: "var(--expense)", hatched: true }]
                  : []),
              ]}
            />
            <MonthChart
              months={monthResults(income.data, expense.data)}
              year={year}
              label={`Einnahmen und Ausgaben pro Monat ${year}, ${scopeLabel.toLowerCase()}`}
            />
          </Card>
          <MonthTable year={year} income={income.data} expense={expense.data} />
          {expense.data.planned && <PlannedLegend />}
        </div>
        <aside className="app-split__aside" aria-label="Konten und Kostenarten">
          <AccountsCard scope={scope} />
          <CostTypeCard year={year} expense={expense.data} search={search} />
          <p className="text-small ff-muted app-footnote">
            Umbuchungen und Saldokorrekturen zählen nicht als Einnahme oder Ausgabe.
          </p>
        </aside>
      </div>
    </>
  );
}

/**
 * The overview of a period (WP-54): income, expenses and result over the period with Ø per month and per year, bars
 * and a table per year, accounts and the fixed/variable split of the period.
 */
function PeriodOverview({
  period,
  scope,
  search,
}: {
  period: Period;
  scope: Scope;
  search: string;
}) {
  const stats = usePeriodStatistics(period, scope);
  const label = periodLabel(period);
  const scopeLabel = SCOPE_LABEL[scope];
  if (stats.error) {
    return <ErrorState title="Übersicht nicht geladen">{errorMessage(stats.error)}</ErrorState>;
  }
  if (!stats.data) return <LoadingState />;
  const data = stats.data;
  const results = yearResults(data);
  const basis = monthBasis(data.months);
  const averages = (figure: PeriodStatistics["income"], kind?: "income" | "expense") =>
    figure.average === undefined ? (
      <span className="text-small ff-muted app-figure-note">{basis}</span>
    ) : (
      <span className="text-small ff-muted app-figure-note">
        Ø <Amount value={cents(figure.average)} kind={kind} /> / Monat · Ø{" "}
        <Amount value={cents(figure.yearAverage ?? 0)} kind={kind} /> / Jahr
      </span>
    );
  const result = cents(data.income.sum - data.expense.sum);
  return (
    <div className="app-split">
      <div className="app-split__main">
        <div className="app-figures">
          <Figure label={`Einnahmen ${label}`}>
            <Amount value={cents(data.income.sum)} kind="income" />
            {averages(data.income)}
          </Figure>
          <Figure label={`Ausgaben ${label}`}>
            <Amount value={cents(data.expense.sum)} kind="expense" />
            {averages(data.expense)}
          </Figure>
          <Figure label={`Ergebnis ${label}`}>
            <Amount value={result} plus />
            <span className="text-small ff-muted app-figure-note">
              {data.savingsRate === undefined
                ? "keine Einnahmen"
                : `${rateLabel(scope)} ${formatPercent(data.savingsRate)}`}
            </span>
          </Figure>
        </div>
        <p className="text-small ff-muted">
          Ø {basis}
          {data.current &&
            `, der laufende Monat zählt nur in den Summen (bis ${formatDate(data.cutoff)})`}
          . Ø pro Jahr = Ø pro Monat × 12.
        </p>
        <Card
          title="Einnahmen und Ausgaben pro Jahr"
          meta={`${label}, ${scopeLabel.toLowerCase()}`}
        >
          <Legend
            items={[
              { label: "Einnahmen", color: "var(--income)" },
              { label: "Ausgaben", color: "var(--expense)" },
            ]}
          />
          <YearChart
            years={results}
            label={`Einnahmen und Ausgaben pro Jahr ${label}, ${scopeLabel.toLowerCase()}`}
          />
        </Card>
        <YearTable label={label} results={results} stats={data} />
      </div>
      <aside className="app-split__aside" aria-label="Konten und Kostenarten">
        <AccountsCard scope={scope} />
        <CostTypeSplitCard
          meta={label}
          fixed={cents(data.fixed.sum)}
          variable={cents(data.variable.sum)}
          search={search}
        />
        <p className="text-small ff-muted app-footnote">
          Umbuchungen und Saldokorrekturen zählen nicht als Einnahme oder Ausgabe, Buchungen nach
          heute auch nicht.
        </p>
      </aside>
    </div>
  );
}

/** Income, expenses and result per year of a period; years without bookings show "–". */
function YearTable({
  label,
  results,
  stats,
}: {
  label: string;
  results: readonly YearResult[];
  stats: PeriodStatistics;
}) {
  return (
    <div className="ff-table-wrap">
      <table className="ff-table">
        <caption className="app-visually-hidden">
          Einnahmen, Ausgaben und Ergebnis pro Jahr {label}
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
              Ergebnis
            </th>
          </tr>
        </thead>
        <tbody>
          {results.map((y) => {
            const yearLabel = (
              <>
                {y.year} {y.current && <Tag>laufend</Tag>}
              </>
            );
            return y.income === 0 && y.expense === 0 ? (
              <tr key={y.year}>
                <th scope="row" className="app-th-plain ff-muted">
                  {yearLabel}
                </th>
                <td className="num ff-muted">–</td>
                <td className="num ff-muted">–</td>
                <td className="num ff-muted">–</td>
              </tr>
            ) : (
              <tr key={y.year}>
                <th scope="row" className="app-th-plain">
                  {yearLabel}
                </th>
                <td className="num">
                  <Amount value={y.income} kind="income" />
                </td>
                <td className="num">
                  <Amount value={y.expense} kind="expense" />
                </td>
                <td className="num">
                  <Amount value={y.result} plus />
                </td>
              </tr>
            );
          })}
        </tbody>
        <tfoot>
          <tr>
            <th scope="row" className="app-th-plain">
              Summe {label}
            </th>
            <td className="num">
              <Amount value={cents(stats.income.sum)} kind="income" />
            </td>
            <td className="num">
              <Amount value={cents(stats.expense.sum)} kind="expense" />
            </td>
            <td className="num">
              <Amount value={cents(stats.income.sum - stats.expense.sum)} plus />
            </td>
          </tr>
        </tfoot>
      </table>
    </div>
  );
}

function NoData({ scope }: { scope: Scope }) {
  const { openCapture } = useCapture();
  const capture = useCaptureEnabled();
  return (
    <EmptyState
      title={`Noch keine Einnahmen oder Ausgaben (${SCOPE_LABEL[scope].toLowerCase()}).`}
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
      Sobald es Buchungen gibt, erscheinen hier die Monate und Summen.
    </EmptyState>
  );
}

function YearFigures({
  year,
  income,
  expense,
}: {
  year: number;
  income: YearReport;
  expense: YearReport;
}) {
  const mark = expense.planned ? "app-planned" : undefined;
  return (
    <div className="app-figures">
      <Figure label={`Einnahmen ${year}`}>
        <Amount value={cents(income.total.year)} kind="income" />
      </Figure>
      <Figure label={`Ausgaben ${year}`}>
        <Amount value={cents(expense.total.year)} kind="expense" className={mark} />
        {expense.planned && <PlannedShare planned={expense.planned} />}
      </Figure>
      <Figure label={`Ergebnis ${year}`}>
        <Amount value={cents(income.total.year - expense.total.year)} plus className={mark} />
      </Figure>
    </div>
  );
}

/** A big number with a small label above (overview and matrix cards). */
export function Figure({ label, children }: { label: ReactNode; children: ReactNode }) {
  return (
    <article className="ff-card">
      <div className="ff-card__meta">{label}</div>
      <div className="ff-balance">{children}</div>
    </article>
  );
}

/** Monthly totals and result (FR-IE-1/2); months without bookings show "–". */
function MonthTable({
  year,
  income,
  expense,
}: {
  year: number;
  income: YearReport;
  expense: YearReport;
}) {
  const months = monthResults(income, expense);
  const mark = expense.planned ? "app-planned" : undefined;
  return (
    <div className="ff-table-wrap">
      <table className="ff-table">
        <caption className="app-visually-hidden">
          Einnahmen, Ausgaben und Ergebnis pro Monat {year}
        </caption>
        <thead>
          <tr>
            <th scope="col">Monat</th>
            <th scope="col" className="num">
              Einnahmen
            </th>
            <th scope="col" className="num">
              Ausgaben
            </th>
            <th scope="col" className="num">
              Ergebnis
            </th>
          </tr>
        </thead>
        <tbody>
          {months.map((m) => {
            const monthMark = m.planned > 0 ? "app-planned" : undefined;
            return m.income === 0 && m.expense === 0 ? (
              <tr key={m.month}>
                <th scope="row" className="app-th-plain ff-muted">
                  {monthName(m.month)}
                </th>
                <td className="num ff-muted">–</td>
                <td className="num ff-muted">–</td>
                <td className="num ff-muted">–</td>
              </tr>
            ) : (
              <tr key={m.month}>
                <th scope="row" className="app-th-plain">
                  {monthName(m.month)}
                </th>
                <td className="num">
                  <Amount value={m.income} kind="income" />
                </td>
                <td className="num">
                  <Amount value={m.expense} kind="expense" className={monthMark} />
                </td>
                <td className="num">
                  <Amount value={m.result} plus className={monthMark} />
                </td>
              </tr>
            );
          })}
        </tbody>
        <tfoot>
          <tr>
            <th scope="row" className="app-th-plain">
              Summe {year}
            </th>
            <td className="num">
              <Amount value={cents(income.total.year)} kind="income" />
            </td>
            <td className="num">
              <Amount value={cents(expense.total.year)} kind="expense" className={mark} />
            </td>
            <td className="num">
              <Amount value={cents(income.total.year - expense.total.year)} plus className={mark} />
            </td>
          </tr>
        </tfoot>
      </table>
    </div>
  );
}

function AccountsCard({ scope }: { scope: Scope }) {
  const accounts = useAccounts();
  const section = accounts.data && overview(accounts.data).sections.find((s) => s.scope === scope);
  return (
    <Card title="Konten" meta={`Stand ${formatDate(todayIso())}`}>
      {accounts.isPending ? (
        <p className="ff-muted app-card-text">Lädt …</p>
      ) : accounts.isError ? (
        <p className="ff-muted app-card-text">{errorMessage(accounts.error)}</p>
      ) : !section ? (
        <p className="ff-muted app-card-text">
          Keine offenen Konten ({SCOPE_LABEL[scope].toLowerCase()}).
        </p>
      ) : (
        <>
          <div className="ff-card__meta">Vermögen {SCOPE_LABEL[scope].toLowerCase()}</div>
          <div className="ff-balance">
            <Amount value={section.total} />
          </div>
          <ul className="ff-subaccounts">
            {section.groups.map((group) => (
              <li key={group.account.id}>
                <span>{groupName(group.account, group.subs.length)}</span>
                <Amount value={cardBalance(group)} />
              </li>
            ))}
          </ul>
        </>
      )}
      <ButtonLink variant="ghost" className="app-card-link" to={ROUTES.accounts}>
        Alle Konten
      </ButtonLink>
    </Card>
  );
}

function groupName(account: Account, subs: number): string {
  return subs > 0 ? `${account.name} (Gruppe)` : account.name;
}

function CostTypeCard({
  year,
  expense,
  search,
}: {
  year: number;
  expense: YearReport;
  search: string;
}) {
  const split = costTypeSplit(expense);
  return (
    <CostTypeSplitCard
      meta={String(year)}
      fixed={split.fixed}
      variable={split.variable}
      search={search}
    >
      {expense.planned?.costType && (
        <p className="text-small ff-muted app-card-text">
          <span className="app-planned">{COST_TYPE_LABEL[expense.planned.costType]}</span> enthält
          die geplante Wunschliste.
        </p>
      )}
    </CostTypeSplitCard>
  );
}

function CostTypeSplitCard({
  meta,
  fixed,
  variable,
  search,
  children,
}: {
  meta: string;
  fixed: Cents;
  variable: Cents;
  search: string;
  children?: ReactNode;
}) {
  const split = { fixed, variable };
  const total = split.fixed + split.variable;
  return (
    <Card title="Fixkosten und Variabel" meta={meta}>
      <Meter
        label={`Fixkosten ${percent(split.fixed, total)} Prozent der Ausgaben`}
        parts={[
          { label: "Fixkosten", value: split.fixed, color: "var(--fixed)" },
          { label: "Variabel", value: split.variable, color: "var(--variable)" },
        ]}
      />
      <dl className="app-split-list">
        <dt>
          <Legend items={[{ label: "Fixkosten", color: "var(--fixed)" }]} />
        </dt>
        <dd>
          <Amount value={split.fixed} />
        </dd>
        <dt>
          <Legend items={[{ label: "Variabel", color: "var(--variable)" }]} />
        </dt>
        <dd>
          <Amount value={split.variable} />
        </dd>
      </dl>
      {children}
      <ButtonLink variant="ghost" className="app-card-link" to={`${ROUTES.expenses}${search}`}>
        Zur Ausgaben-Matrix
      </ButtonLink>
    </Card>
  );
}
