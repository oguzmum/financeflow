import { Link } from "react-router";
import type { components } from "../../api/schema";
import { ROUTES } from "../../app/navigation";
import { Amount, Button, CategoryChip } from "../../components";
import { cents } from "../../lib/money";
import type { CategoryInfo } from "../bookings/model";
import { type YearMonth, monthTitle, stepMonth } from "./model";

type AccountRef = components["schemas"]["AccountRef"];
type CategoryRef = components["schemas"]["CategoryRef"];

/** The order's name as a link to its detail page. */
export function OrderName({ id, name, muted }: { id: number; name: string; muted?: boolean }) {
  return (
    <Link
      to={`${ROUTES.standingOrders}/${id}`}
      className={`text-body-strong app-so-order-link${muted ? " ff-muted" : ""}`}
    >
      {name}
    </Link>
  );
}

/**
 * The recommended monthly transfer (ADR-0009 §5): dashed and muted, so it can't be mistaken for an amount that counts.
 * Display only, never part of a sum.
 */
export function RecommendationTag({ value }: { value: number }) {
  return (
    <span className="app-so-reco" title="Nur ein Hinweis, zählt in keiner Summe">
      Empfehlung <Amount value={cents(value)} />
    </span>
  );
}

/** Category chip for income and expenses; "→ Ziel" for transfers, or "← Quelle" for a transfer into the account. */
export function CategoryOrTarget({
  category,
  toAccount,
  from,
  index,
}: {
  category?: CategoryRef;
  toAccount?: AccountRef;
  from?: AccountRef;
  index: ReadonlyMap<number, CategoryInfo>;
}) {
  if (from) return <span>← {from.name}</span>;
  if (toAccount) return <span>→ {toAccount.name}</span>;
  if (!category) return <span className="ff-muted">—</span>;
  return (
    <CategoryChip
      main={category.main}
      sub={category.subcategory}
      costType={index.get(category.id)?.costType ?? "variable"}
    />
  );
}

export function MonthStepper({
  month,
  onChange,
  isFirst = false,
  isLast = false,
}: {
  month: YearMonth;
  onChange: (month: YearMonth) => void;
  isFirst?: boolean;
  isLast?: boolean;
}) {
  return (
    <div className="app-so-month">
      <Button
        variant="ghost"
        className="app-so-month__step"
        aria-label="Vorheriger Monat"
        disabled={isFirst}
        onClick={() => onChange(stepMonth(month, -1))}
      >
        ‹
      </Button>
      <span className="text-body-strong app-so-month__title" aria-live="polite">
        {monthTitle(month)}
      </span>
      <Button
        variant="ghost"
        className="app-so-month__step"
        aria-label="Nächster Monat"
        disabled={isLast}
        onClick={() => onChange(stepMonth(month, 1))}
      >
        ›
      </Button>
    </div>
  );
}
