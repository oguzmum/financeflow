# ADR-0014: Comparing an early repayment with keeping the money

- **Status:** Superseded by [ADR-0015](0015-repayment-plans.md)
- **Date:** 2026-12-26
- **Related:** FR-PRJ-3, ADR-0001, ADR-0010, ADR-0011, WP-56

## Context

- A planned extra payment (ADR-0010 §2.5) shows its effect on the schedule, but not whether it pays off compared with leaving the money invested or in a savings account.
- ADR-0010 doesn't subtract the remaining debt from the total wealth, so the wealth figures can't answer it either.
- The answer depends on assumptions (return, savings interest, taxes, fee) that aren't contract data.

## Options considered

| Question | Chosen | Not chosen |
|---|---|---|
| What is compared | **The end value of this one amount** in three variants | Net worth with all accounts and debts (would contradict ADR-0010 §4) |
| Until when | **The payoff date without the extra payment**, the same day for all variants | A free horizon (after the payoff nothing about the loan changes any more) |
| Value of repaying | **Every later payment it saves**, put into savings on its due date | Saved interest only (ignores when the money comes back) |
| Tax on the gains so far | **Owed in every variant:** now when selling, at the end when keeping | Only when selling (makes selling look worse than it is) |
| Storage | **Nothing stored**; the chosen repayment becomes an ordinary extra payment | Saved scenarios (needs tables, no use yet) |

## Decision

`RepaymentComparison` in `planning/domain` computes, for an amount on a future date:

1. **Keep:** amount × (1 + return)^(days / 365) − tax on that gain − tax on the gains so far. A loss isn't taxed.
2. **Savings:** (amount − sale tax) × (1 + savings interest)^(days / 365). Interest is not taxed.
3. **Repay:** repayment = (amount − sale tax) / (1 + fee), rounded down, capped at the remaining debt. The schedule is computed with and without it; the differences of the payments, plus what is left over, earn savings interest until the end.
4. **Break-even return:** the return at which 1 equals 3, solved directly.

Each value is rounded half-up to cents once (ADR-0001 §6). On a tie the variant with more money available is marked. The result shows what stays available in each variant, because repaid money is gone. The UI calls it a calculation, not advice.

## Consequences

- **Positive:** one rule for loans with and without a balloon payment; reuses the schedule; no migration.
- **Negative / accepted trade-offs:**
  - Constant return and interest; the risk of the investment is not in the figures.
  - The fee is shown but not planned as a payment.
  - Monthly interest (ADR-0010) ignores the days between an extra payment and the next due date.
  - The interest rate is the nominal one (Sollzins). An effective rate entered instead overstates the interest.
- **Follow-ups:** general scenarios (moving out, part-time, yearly repayments) only if needed.
