import { describe, expect, it } from "vitest";
import { invoicingGap, performanceRows } from "./performance-series";

describe("performanceRows", () => {
  it("aligns the series with the labels, the schedule only if there is one", () => {
    const rows = performanceRows(["a", "b"], {
      performance: [100, null],
      invoiced: [50, null],
      scheduled: [0, 300],
    });
    expect(rows).toEqual([
      { period: "a", performance: 100, invoiced: 50, scheduled: 0 },
      { period: "b", performance: null, invoiced: null, scheduled: 300 },
    ]);
    const plain = performanceRows(["a"], {
      performance: [1],
      invoiced: [2],
      scheduled: null,
    });
    expect(plain[0]).not.toHaveProperty("scheduled");
  });
});

describe("invoicingGap", () => {
  it("is positive when performed ahead of the invoices", () => {
    expect(invoicingGap({ performedSum: 1200, invoicedSum: 200 })).toBe(1000);
    expect(invoicingGap({ performedSum: 100, invoicedSum: 300 })).toBe(-200);
  });
});
