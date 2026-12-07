import { describe, expect, it } from "vitest";
import type { ChartRow } from "./absence-chart-model";
import { rowsWithEntries } from "./absence-team-rows";

const row = (key: string, bars: number, availabilities?: number): ChartRow =>
  ({
    key,
    name: key,
    own: false,
    bars: Array.from({ length: bars }, () => ({})),
    availabilities:
      availabilities == null
        ? undefined
        : Array.from({ length: availabilities }, () => ({})),
  }) as ChartRow;

describe("rowsWithEntries", () => {
  it("keeps the rows with a vacation or an availability entry in the period", () => {
    const rows = [
      row("vacation", 1),
      row("none", 0),
      row("availability", 0, 1),
      row("empty", 0, 0),
    ];
    expect(rowsWithEntries(rows).map((it) => it.key)).toEqual([
      "vacation",
      "availability",
    ]);
  });
});
