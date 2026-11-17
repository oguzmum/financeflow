/**
 * Money in the frontend (ADR-0001, ADR-0006): amounts are integer cents, exactly as the API sends them.
 * Dividing by 100 happens only inside `formatCents`, for display. Never calculate with the divided value.
 */

/** Integer cents. Branded so a plain `number` (e.g. euros) can't be passed where cents are expected. */
export type Cents = number & { readonly __brand: "Cents" };

/** Wraps an integer from the API (or a calculation in cents) as `Cents`. */
export function cents(value: number): Cents {
  if (!Number.isSafeInteger(value)) {
    throw new RangeError(`not a safe integer number of cents: ${value}`);
  }
  return value as Cents;
}

const EUR = new Intl.NumberFormat("de-DE", { style: "currency", currency: "EUR" });

/** `123456` → `"1.234,56 €"` (with a no-break space before €, same as the backend's MoneyFormat). */
export function formatCents(value: Cents): string {
  return EUR.format(value / 100);
}

// Digits with correct thousands groups ("1.234.567") or none ("1234567"), then up to 2 decimals after a comma
const AMOUNT_INPUT = /^(\d{1,3}(?:\.\d{3})+|\d+)(?:,(\d{1,2}))?$/;

/**
 * Parses a typed-in amount (`"6,14"`, `"46"`, `"12,5"`, `"1.234,56"`, optionally with a trailing `€`) into cents.
 * Parsed as a string, never through `parseFloat` (ADR-0001 §5).
 *
 * Returns `null` for anything that isn't a positive amount with at most 2 decimals: a booking amount is always > 0,
 * and fractions of a cent can't be typed in.
 */
export function parseAmountInput(text: string): Cents | null {
  const value = parseMagnitude(text.trim().replace(/\s*€$/, ""));
  if (value === null || value <= 0n) {
    return null;
  }
  return cents(Number(value));
}

/**
 * Parses a typed-in account balance into signed cents: like `parseAmountInput`, but `0` is allowed and a leading
 * minus (`-` or the typographic `−`) makes it negative (an overdrawn account, a credit card).
 */
export function parseBalanceInput(text: string): Cents | null {
  const match = /^([-−]?)\s*(.*)$/.exec(text.trim().replace(/\s*€$/, ""));
  const value = parseMagnitude(match?.[2] ?? "");
  if (value === null) {
    return null;
  }
  // "-0" is plain 0, not JavaScript's -0
  return cents(match?.[1] && value > 0n ? -Number(value) : Number(value));
}

/** Unsigned amount text → cents as a bigint, `null` if malformed or beyond the safe integer range. */
function parseMagnitude(text: string): bigint | null {
  const match = AMOUNT_INPUT.exec(text);
  if (!match) {
    return null;
  }
  const euros = (match[1] ?? "").replaceAll(".", "");
  const fraction = (match[2] ?? "").padEnd(2, "0");
  const value = BigInt(euros) * 100n + BigInt(fraction);
  return value > BigInt(Number.MAX_SAFE_INTEGER) ? null : value;
}
