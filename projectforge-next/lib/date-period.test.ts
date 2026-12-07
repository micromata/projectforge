import { describe, expect, it } from "vitest";
import {
  PERIOD_KINDS,
  periodKindOf,
  periodKindsOf,
  TERM_KIND_IDS,
  type PeriodKindId,
} from "./date-period";

/** The vocabulary itself: which kinds there are, and how one is looked up. What each of them computes is in ./date-period-kinds.test.ts. */
describe("PERIOD_KINDS", () => {
  it("offers the calendar week, month, quarter and year, the fiscal year, the four terms and the kinds up to today", () => {
    // The order a picker shows its selection in: the calendar week, month and year first, then the terms
    // rising in length, and "Jahr bis heute" after "Jahr".
    expect(PERIOD_KINDS.map((kind) => kind.id)).toEqual([
      "week",
      "month",
      "quarter",
      "year",
      "fiscalYear",
      "termWeek",
      "termMonth",
      "termThreeMonths",
      "termYear",
      "yearToDate",
      "calendarYearToDate",
      "fiscalYearToDate",
    ]);
  });

  it("has unique ids", () => {
    const ids = PERIOD_KINDS.map((kind) => kind.id);
    expect(new Set(ids).size).toBe(ids.length);
  });

  it("names every text as a key of its own, so the i18n scanner finds it", () => {
    for (const kind of PERIOD_KINDS) {
      for (const key of [
        kind.labelKey,
        kind.shortLabelKey,
        kind.tooltipPreviousKey,
        kind.tooltipNextKey,
        // Optional: a term has no current period to jump to.
        ...(kind.tooltipCurrentKey ? [kind.tooltipCurrentKey] : []),
      ]) {
        expect(key, kind.id).toMatch(/^[a-zA-Z0-9]+(\.[a-zA-Z0-9]+)+$/);
      }
    }
  });

  it("lists the terms as the ids a period of performance offers", () => {
    expect(TERM_KIND_IDS).toEqual([
      "termWeek",
      "termMonth",
      "termThreeMonths",
      "termYear",
    ]);
  });
});

describe("periodKindsOf", () => {
  it("resolves the ids named, in the order the kinds are offered in", () => {
    expect(
      periodKindsOf(["termYear", "termWeek"]).map((kind) => kind.id)
    ).toEqual(["termWeek", "termYear"]);
    expect(
      periodKindsOf(["yearToDate", "month"]).map((kind) => kind.id)
    ).toEqual(["month", "yearToDate"]);
  });

  it("offers nothing for an empty list or none at all", () => {
    expect(periodKindsOf([])).toEqual([]);
    expect(periodKindsOf(undefined)).toEqual([]);
  });

  it("drops an id that is no kind", () => {
    // A name that is no kind, as a stored filter of an older version could hold one.
    expect(
      periodKindsOf(["semester" as PeriodKindId, "month"]).map(
        (kind) => kind.id
      )
    ).toEqual(["month"]);
  });
});

describe("periodKindsOf and the fiscal year", () => {
  const ids: PeriodKindId[] = [
    "month",
    "fiscalYear",
    "termYear",
    "yearToDate",
    "calendarYearToDate",
    "fiscalYearToDate",
  ];
  const berlin = { locale: "de-DE", timeZone: "Europe/Berlin" };

  it("leaves the fiscal year and both years up to today out where it is the calendar year, so nothing on screen tells them apart", () => {
    const today = ["month", "termYear", "yearToDate"];
    expect(periodKindsOf(ids).map((kind) => kind.id)).toEqual(today);
    expect(periodKindsOf(ids, berlin).map((kind) => kind.id)).toEqual(today);
    expect(
      periodKindsOf(ids, { ...berlin, fiscalYearStartMonth: 1 }).map(
        (kind) => kind.id
      )
    ).toEqual(today);
  });

  it("offers it where the fiscal year begins in another month", () => {
    expect(
      periodKindsOf(ids, { ...berlin, fiscalYearStartMonth: 11 }).map(
        (kind) => kind.id
      )
    ).toEqual(ids);
  });
});

describe("periodKindOf", () => {
  it("finds the kind by its id", () => {
    expect(periodKindOf("termThreeMonths")?.id).toBe("termThreeMonths");
  });

  it("has nothing for no selection", () => {
    expect(periodKindOf(null)).toBeNull();
    expect(periodKindOf(undefined)).toBeNull();
  });

  it("has nothing for a name that is no kind", () => {
    // What a stored filter can carry: the id comes back from the backend as a plain string, and one
    // written by an older version of the app must not resolve to something else.
    expect(periodKindOf("threeMonths")).toBeNull();
    expect(periodKindOf("")).toBeNull();
  });
});
