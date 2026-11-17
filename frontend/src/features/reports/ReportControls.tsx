import type { Scope } from "../../api/types";
import { Field, Segmented, Select } from "../../components";
import { SCOPES, SCOPE_LABEL } from "../accounts/model";
import { yearOptions } from "./model";

type Props = {
  year: number;
  years: readonly number[];
  scope: Scope;
  onChange: (patch: { year?: number; scope?: Scope }) => void;
};

/** Year select (FR-IE-3: every year with data) and the private/business switch (FR-ACC-5) of the report pages. */
export function ReportControls({ year, years, scope, onChange }: Props) {
  return (
    <>
      <Field label="Jahr" className="app-year">
        {(control) => (
          <Select
            {...control}
            value={year}
            onChange={(event) => onChange({ year: Number(event.target.value) })}
          >
            {yearOptions(years, year).map((option) => (
              <option key={option} value={option}>
                {option}
              </option>
            ))}
          </Select>
        )}
      </Field>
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
