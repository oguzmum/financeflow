# WP-21: Money type & German formatting

|                |                                                                            |
| -------------- | -------------------------------------------------------------------------- |
| **Owner**      | `me`                                                                       |
| **Phase**      | 6 · Build: core logic                                                      |
| **Status**     | done                                                                       |
| **Depends on** | [WP-06](WP-06-money-representation.md), [WP-19](WP-19-project-skeleton.md) |

## Goal

Implement the decisions of WP-06 as a small, well-tested building block.

## Definition of done

- [x] Money value type with arithmetic, comparison, allocation-by-ratios
- [x] Parsing the CSV amount format, formatting as `1.234,56 €`
- [x] Property-based tests (e.g. allocation never loses or creates a cent)
- [x] Reviewed by Claude

## Learning goals & concepts

- Value objects & immutability
- Property-based testing

## Reading

- Hypothesis / jqwik / fast-check docs, depending on stack

## Log

- 2026-11-15:
  - **Backend** (`financeflow.shared`): `Money` record around `long cents` (plus/minus/negate/sum, `Comparable`, overflow throws). `allocate(List<Long> ratios)` = largest remainder method (ADR-0001 §7), exact via `BigInteger`, works for negative values too. `MoneyFormat.format` → `1.234,56 €` by hand (no locale data), `MoneyFormat.parseCsvAmount` → decimal parse, half-up to cents, rejects deviations ≥ 0.000001, `.`, signs and zero.
  - **Naming:** ADR-0001 calls the type `Amount` (always positive), ADR-0006 `Money`. Went with `Money` and made it **signed**, because balances, sums and differences can be ≤ 0. "Amount > 0" stays a rule of bookings (DB `CHECK`, later the booking service), not of the type.
  - **jOOQ:** forced type in `src/build/JooqCodegen.java` maps `booking.amount` to `Money` via an inline converter, so the converter needs no jOOQ dependency in `shared` (ArchUnit rule). `JooqMoneyMappingTest` guards it.
  - **Frontend** (`src/lib/money.ts`): branded `Cents`, `formatCents` (`Intl.NumberFormat`, same output as the backend incl. the no-break space), `parseAmountInput` for typed-in amounts (`6,14`, `46`, `12,5`, `1.234,56`, optional `€`), string-based via `BigInt`, `null` for invalid / ≤ 0 / > 2 decimals.
  - **Property tests:** jqwik 1.10.2 (runs fine on JUnit 6 despite targeting Platform 1.14) and fast-check 4.10.2. Allocation never loses or creates a cent, every share within 1 ct of its exact value, zero ratio gets 0, equal ratios differ by ≤ 1 ct; format ↔ parse round trips; float artifacts round to the right cent. Mutation check: dropping the leftover-cent step makes `allocationNeverLosesOrCreatesACent` fail at once.
  - `./mvnw verify` green (58 unit, 56 integration, 39 frontend tests).
