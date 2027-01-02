import type { Scope } from "../../api/types";
import { Field, Segmented, Select } from "../../components";
import { SCOPES, SCOPE_LABEL } from "../accounts/model";
import { yearOptions } from "./model";
import { type Period, periodYears } from "./period";

type Patch = {
  year?: number;
  scope?: Scope;
  period?: "all" | { from: number; to: number };
};

type Props = {
  year: number;
  years: readonly number[];
  scope: Scope;
  /** Set when "Gesamt" or a range is shown instead of one year (WP-54). */
  period?: Period;
  onChange: (patch: Patch) => void;
};

const ALL = "gesamt";
const RANGE = "zeitraum";

/**
 * Year select (FR-IE-3: every year with data and the current one, plus "Gesamt" and "Zeitraum …" from WP-54) and the private/business
 * switch (FR-ACC-5) of the report pages. A range shows two more selects, von and bis.
 */
export function ReportControls({ year, years, scope, period, onChange }: Props) {
  const current = new Date().getFullYear();
  const choices = years.length > 0 ? years : [year];
  const first = Math.min(...choices.filter((y) => y <= current), current);
  const value = period ? (period.all ? ALL : RANGE) : String(year);

  const pick = (next: string) => {
    if (next === ALL) onChange({ period: "all" });
    else if (next === RANGE) onChange({ period: period ?? { from: first, to: current } });
    else onChange({ year: Number(next) });
  };

  // von/bis: every year with data and the ends of the shown range, newest first
  const rangeYears = period
    ? [
        ...new Set([...choices, current, ...periodYears({ from: period.from, to: period.to })]),
      ].sort((a, b) => b - a)
    : [];

  return (
    <>
      <Field label="Jahr" className="app-year">
        {(control) => (
          <Select {...control} value={value} onChange={(event) => pick(event.target.value)}>
            <option value={ALL}>Gesamt</option>
            <option value={RANGE}>Zeitraum …</option>
            {yearOptions(years, year, current).map((option) => (
              <option key={option} value={option}>
                {option}
              </option>
            ))}
          </Select>
        )}
      </Field>
      {period && !period.all && (
        <>
          <Field label="von" className="app-year">
            {(control) => (
              <Select
                {...control}
                value={period.from}
                onChange={(event) =>
                  onChange({ period: { from: Number(event.target.value), to: period.to } })
                }
              >
                {rangeYears
                  .filter((y) => y <= period.to)
                  .map((option) => (
                    <option key={option} value={option}>
                      {option}
                    </option>
                  ))}
              </Select>
            )}
          </Field>
          <Field label="bis" className="app-year">
            {(control) => (
              <Select
                {...control}
                value={period.to}
                onChange={(event) =>
                  onChange({ period: { from: period.from, to: Number(event.target.value) } })
                }
              >
                {rangeYears
                  .filter((y) => y >= period.from)
                  .map((option) => (
                    <option key={option} value={option}>
                      {option}
                    </option>
                  ))}
              </Select>
            )}
          </Field>
        </>
      )}
      <Segmented
        label="Bereich"
        className="app-scope"
        options={SCOPES.map((value) => ({ value, label: SCOPE_LABEL[value] }))}
        value={scope}
        onChange={(value) => onChange({ scope: value })}
      />
    </>
  );
}
