import { type AmountKind, formatAmount } from "../lib/format";
import type { Cents } from "../lib/money";

type AmountProps = {
  value: Cents;
  /** Sign and color by booking kind; `neutral` (default) signs by the value itself. */
  kind?: AmountKind;
  /** `neutral` only: show `+` for positive values (results, differences). */
  plus?: boolean;
  className?: string;
};

/** Amount cell (WP-17): tabular figures, right-aligned, colored by kind. Color never carries meaning alone. */
export function Amount({ value, kind = "neutral", plus = false, className }: AmountProps) {
  const classes = ["ff-amount", `ff-amount--${kind}`, className].filter(Boolean).join(" ");
  return <span className={classes}>{formatAmount(value, kind, plus)}</span>;
}
