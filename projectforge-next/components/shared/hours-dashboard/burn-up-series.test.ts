import { describe, expect, it } from "vitest";
import { burnUpRows, overBudgetStop } from "./burn-up-series";

const H = 3_600_000;

describe("burnUpRows", () => {
  it("splits the fill at the budget and ends the curve at a null", () => {
    const rows = burnUpRows(["a", "b", "c"], [2 * H, 6 * H, null], 4);
    expect(rows.map((r) => r.cumulative)).toEqual([2, 6, null]);
    expect(rows.map((r) => r.withinBudget)).toEqual([2, 4, null]);
    expect(rows.map((r) => r.overBudget)).toEqual([4, 6, null]);
    expect(rows[0].ideal).toBeUndefined();
  });

  it("adds the planned course if given", () => {
    const rows = burnUpRows(["a", "b"], [H, 2 * H], 4, [2 * H, null]);
    expect(rows.map((r) => r.ideal)).toEqual([2, null]);
  });
});

describe("overBudgetStop", () => {
  it("is the budget's position within the line's height", () => {
    const rows = burnUpRows(["a", "b", "c"], [0, 4 * H, 8 * H], 6);
    expect(overBudgetStop(rows, 6)).toBe(0.25);
  });

  it("is null below the budget and ignores the nulls after today", () => {
    expect(overBudgetStop(burnUpRows(["a", "b"], [H, null], 6), 6)).toBeNull();
    expect(overBudgetStop(burnUpRows(["a"], [null], 6), 6)).toBeNull();
  });
});
