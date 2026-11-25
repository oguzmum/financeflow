import { describe, expect, it } from "vitest";
import { ACCOUNTS } from "../../test/fakeApi";
import { ACCOUNT_HISTORY, EMPTY_HISTORY } from "./fixtures";
import { balancePickerGroups, newestFirst, parseRange, rangeParam, summary } from "./model";

describe("balance history model", () => {
  it("reads and writes the range in German", () => {
    expect(parseRange("5j")).toBe("5y");
    expect(parseRange("alles")).toBe("all");
    expect(parseRange(null)).toBe("12m");
    expect(parseRange("7m")).toBe("12m");
    expect(rangeParam("all")).toBe("alles");
  });

  it("adds the closed accounts of the scope under Geschlossen", () => {
    const groups = balancePickerGroups(ACCOUNTS, "private");
    expect(groups.map((g) => g.label)).toEqual([
      "Summen",
      "Girokonto",
      "Weitere Konten",
      "Geschlossen",
    ]);
    expect(groups.at(-1)!.options).toEqual([{ value: "konto-4", label: "Altkonto (bis 01/2024)" }]);
    expect(balancePickerGroups(ACCOUNTS, "business").map((g) => g.label)).toEqual(["Summen"]);
  });

  it("sums up the range", () => {
    const s = summary(ACCOUNT_HISTORY)!;
    expect(s.balance).toBe(305950);
    expect(s.change).toBe(205950);
    expect(s.highest).toMatchObject({ balance: 422755, month: { month: 10 } });
    expect(s.lowest).toMatchObject({ balance: -11235, month: { month: 8 } });
    expect(summary(EMPTY_HISTORY)).toBeNull();
    expect(newestFirst(ACCOUNT_HISTORY.months).map((m) => m.month)).toEqual([11, 10, 9, 8]);
  });
});
