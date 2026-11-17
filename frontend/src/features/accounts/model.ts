/**
 * Pure logic behind the account screen (WP-29): labels, grouping by scope and parent, name check and the preview of
 * a balance correction. No React here, so it is unit-tested directly.
 */
import type { Account, AccountKind, Scope } from "../../api/types";
import { type Cents, cents, parseBalanceInput } from "../../lib/money";

export const ACCOUNT_KIND_LABEL: Record<AccountKind, string> = {
  checking: "Girokonto",
  savings: "Sparkonto",
  cash: "Bargeld",
  brokerage: "Depot",
};

export const ACCOUNT_KINDS: readonly AccountKind[] = ["checking", "savings", "cash", "brokerage"];

export const SCOPE_LABEL: Record<Scope, string> = {
  private: "Privat",
  business: "Geschäftlich",
};

export const SCOPES: readonly Scope[] = ["private", "business"];

/** A top-level account with its open sub-accounts, shown as one card. */
export type AccountGroup = { account: Account; subs: Account[] };

export type ScopeSection = { scope: Scope; total: Cents; groups: AccountGroup[] };

export type AccountOverview = { sections: ScopeSection[]; closed: Account[]; openCount: number };

/**
 * Splits the account list (`GET /accounts`: top-level sorted by name, each followed by its sub-accounts) into one
 * section per scope with open accounts, and the closed accounts. A closed sub-account of an open parent goes to the
 * closed list, not into the card. A scope without open accounts is left out.
 */
export function overview(accounts: readonly Account[]): AccountOverview {
  const open = accounts.filter((account) => !account.closedOn);
  const sections = SCOPES.map((scope) => {
    const inScope = open.filter((account) => account.scope === scope);
    const groups = inScope
      .filter((account) => account.parentId === undefined)
      .map((account) => ({
        account,
        subs: inScope.filter((sub) => sub.parentId === account.id),
      }));
    const total = inScope.reduce((sum, account) => sum + account.balance, 0);
    return { scope, total: cents(total), groups };
  }).filter((section) => section.groups.length > 0);
  const closed = accounts
    .filter((account) => account.closedOn)
    .sort((a, b) => (b.closedOn ?? "").localeCompare(a.closedOn ?? ""));
  return { sections, closed, openCount: open.length };
}

/** The balance a card shows big: the group balance when there are sub-accounts, else the own balance. */
export function cardBalance(group: AccountGroup): Cents {
  return cents(
    group.subs.length > 0
      ? (group.account.groupBalance ?? group.account.balance)
      : group.account.balance,
  );
}

export const NAME_MAX = 60;

/** Same limits as the contract (1–60 characters after trimming); `undefined` when the name is fine. */
export function nameError(name: string): string | undefined {
  const trimmed = name.trim();
  if (trimmed === "") return "Bitte einen Namen eingeben.";
  if (trimmed.length > NAME_MAX) return `Höchstens ${NAME_MAX} Zeichen.`;
  return undefined;
}

/**
 * What a balance correction would book: the difference between the typed real balance and the computed one.
 * `null` while the input is not a valid amount.
 */
export function correctionPreview(realInput: string, computed: Cents): Cents | null {
  const real = parseBalanceInput(realInput);
  if (real === null) return null;
  return cents(real - computed);
}
