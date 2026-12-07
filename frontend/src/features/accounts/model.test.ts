import { describe, expect, it } from "vitest";
import type { Account } from "../../api/types";
import { cents } from "../../lib/money";
import { cardBalance, correctionPreview, nameError, overview } from "./model";

const account = (partial: Partial<Account> & Pick<Account, "id" | "name">): Account => ({
  annualCostsReserve: false,
  kind: "checking",
  scope: "private",
  balance: 0,
  ...partial,
});

describe("overview", () => {
  const accounts: Account[] = [
    account({ id: 1, name: "Girokonto", balance: 100000, groupBalance: 600000 }),
    account({ id: 2, name: "Notgroschen", kind: "savings", parentId: 1, balance: 500000 }),
    account({
      id: 3,
      name: "Alter Spartopf",
      kind: "savings",
      parentId: 1,
      closedOn: "2023-05-31",
    }),
    account({ id: 4, name: "Bargeld", kind: "cash", balance: 5000 }),
    account({ id: 5, name: "Geschäftskonto", scope: "business", balance: 250000 }),
    account({ id: 6, name: "Kreditkarte", closedOn: "2024-01-31" }),
  ];

  it("groups open accounts by scope and parent, with the scope total", () => {
    const result = overview(accounts);
    expect(result.sections.map((section) => section.scope)).toEqual(["private", "business"]);
    const [privat, business] = result.sections;
    expect(privat!.groups.map((group) => group.account.name)).toEqual(["Girokonto", "Bargeld"]);
    expect(privat!.groups[0]!.subs.map((sub) => sub.name)).toEqual(["Notgroschen"]);
    expect(privat!.total).toBe(605000);
    expect(business!.total).toBe(250000);
    expect(result.openCount).toBe(4);
  });

  it("lists closed accounts separately, most recently closed first, sub-accounts included", () => {
    expect(overview(accounts).closed.map((closed) => closed.name)).toEqual([
      "Kreditkarte",
      "Alter Spartopf",
    ]);
  });

  it("leaves out a scope without open accounts", () => {
    const result = overview([
      account({ id: 1, name: "Altes Geschäftskonto", scope: "business", closedOn: "2020-01-01" }),
    ]);
    expect(result.sections).toEqual([]);
    expect(result.closed).toHaveLength(1);
  });
});

describe("cardBalance", () => {
  const parent = account({ id: 1, name: "Girokonto", balance: 100, groupBalance: 600 });

  it("shows the group balance when the card has sub-accounts", () => {
    expect(
      cardBalance({ account: parent, subs: [account({ id: 2, name: "Sub", parentId: 1 })] }),
    ).toBe(600);
  });

  it("shows the own balance otherwise", () => {
    expect(cardBalance({ account: parent, subs: [] })).toBe(100);
  });
});

describe("nameError", () => {
  it.each([
    ["", "Bitte einen Namen eingeben."],
    ["   ", "Bitte einen Namen eingeben."],
    ["x".repeat(61), "Höchstens 60 Zeichen."],
  ])("%j → %s", (name, message) => {
    expect(nameError(name)).toBe(message);
  });

  it("accepts 60 characters, measured after trimming", () => {
    expect(nameError(` ${"x".repeat(60)} `)).toBeUndefined();
  });
});

describe("correctionPreview", () => {
  it("is the difference between real and computed balance", () => {
    expect(correctionPreview("80,00", cents(8450))).toBe(-450);
    expect(correctionPreview("100", cents(8450))).toBe(1550);
    expect(correctionPreview("84,50", cents(8450))).toBe(0);
    expect(correctionPreview("−20", cents(1000))).toBe(-3000);
  });

  it("is null while the input is not an amount", () => {
    expect(correctionPreview("", cents(0))).toBeNull();
    expect(correctionPreview("8,4,5", cents(0))).toBeNull();
  });
});
