import { afterEach, describe, expect, it, vi } from "vitest";
import type { FormatContext } from "@/lib/format";
import { periodKindsOf } from "@/lib/date-period";
import {
  defaultFilterPeriodKindIds,
  editedDateValue,
  editedInstantValue,
  pageablePeriodOf,
  refreshedPeriodValues,
  steppedPeriodValue,
} from "./filter-period";

const berlin: FormatContext = { locale: "de-DE", timeZone: "Europe/Berlin" };
// The two arts the invoice list offers; `month` snaps, `yearToDate` moves with the calendar.
const kinds = periodKindsOf(["month", "yearToDate"]);

describe("pageablePeriodOf", () => {
  it("names the art a stored periodKind carries", () => {
    const period = pageablePeriodOf(
      { from: "2026-05-01", to: "2026-05-31", periodKind: "month" },
      kinds,
      berlin
    );
    expect(period?.kind.id).toBe("month");
    expect(period?.anchor).toBe("2026-05-01");
  });

  it("infers the art from a range that is a whole period", () => {
    // A calendar month typed by hand, no periodKind stored — still pageable.
    expect(
      pageablePeriodOf({ from: "2026-05-01", to: "2026-05-31" }, kinds, berlin)
        ?.kind.id
    ).toBe("month");
  });

  it("is null for a range that is no period", () => {
    expect(
      pageablePeriodOf({ from: "2026-05-03", to: "2026-05-20" }, kinds, berlin)
    ).toBeNull();
    expect(pageablePeriodOf(undefined, kinds, berlin)).toBeNull();
    // A half-open range is not a period, however it is written.
    expect(pageablePeriodOf({ from: "2026-05-01" }, kinds, berlin)).toBeNull();
  });
});

describe("the custom (free-range) marker", () => {
  // A range that IS a whole calendar month, but the user released the art for a free range.
  const freeMonth = {
    from: "2026-05-01",
    to: "2026-05-31",
    periodKind: "custom",
  };

  it("is no pageable period however whole the two dates are", () => {
    // Without the marker this exact range infers `month` (see above) — the marker is what stops it.
    expect(pageablePeriodOf(freeMonth, kinds, berlin)).toBeNull();
  });

  it("lets a begin be retyped off the first without snapping back", () => {
    // The whole point: under `month` this begin would snap to 2026-05-01; here it stays and the art goes.
    expect(
      editedDateValue(freeMonth, "from", "2026-05-15", kinds, berlin)
    ).toEqual({ from: "2026-05-15", to: "2026-05-31", periodKind: undefined });
  });
});

describe("steppedPeriodValue", () => {
  const may = { from: "2026-05-01", to: "2026-05-31", periodKind: "month" };

  it("pages a month forward and keeps the art on the value", () => {
    expect(steppedPeriodValue(may, 1, kinds, berlin)).toEqual({
      from: "2026-06-01",
      to: "2026-06-30",
      periodKind: "month",
    });
  });

  it("pages a month back", () => {
    expect(steppedPeriodValue(may, -1, kinds, berlin)).toEqual({
      from: "2026-04-01",
      to: "2026-04-30",
      periodKind: "month",
    });
  });

  it("stamps the inferred art onto a hand-typed whole month", () => {
    expect(
      steppedPeriodValue(
        { from: "2026-05-01", to: "2026-05-31" },
        1,
        kinds,
        berlin
      )
    ).toEqual({ from: "2026-06-01", to: "2026-06-30", periodKind: "month" });
  });

  it("is null when there is nothing to page", () => {
    expect(
      steppedPeriodValue(
        { from: "2026-05-03", to: "2026-05-20" },
        1,
        kinds,
        berlin
      )
    ).toBeNull();
  });
});

describe("editedDateValue", () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  // All the arts an invoice list can offer, so a begin edit finds whichever one is in effect.
  const all = periodKindsOf([
    "month",
    "termThreeMonths",
    "termYear",
    "yearToDate",
  ]);

  it("drags a term's end along a begin typed by hand, keeping the art", () => {
    // termYear from 15.03. ends on 14.03. a year on; the begin stays where it was typed.
    expect(
      editedDateValue(
        { from: "2026-05-01", to: "2027-04-30", periodKind: "termYear" },
        "from",
        "2026-03-15",
        all,
        berlin
      )
    ).toEqual({
      from: "2026-03-15",
      to: "2027-03-14",
      periodKind: "termYear",
    });
  });

  it("snaps a calendar month's begin to the first and the end to the last", () => {
    expect(
      editedDateValue(
        { from: "2026-05-01", to: "2026-05-31", periodKind: "month" },
        "from",
        "2026-03-15",
        all,
        berlin
      )
    ).toEqual({
      from: "2026-03-01",
      to: "2026-03-31",
      periodKind: "month",
    });
  });

  it("keeps 'Jahr bis heute' ending today when its begin is typed", () => {
    vi.useFakeTimers().setSystemTime(new Date("2026-08-22T10:00:00.000Z"));
    expect(
      editedDateValue(
        { from: "2025-11-01", to: "2026-08-22", periodKind: "yearToDate" },
        "from",
        "2026-03-15",
        all,
        berlin
      )
    ).toEqual({
      from: "2026-03-15",
      to: "2026-08-22",
      periodKind: "yearToDate",
    });
  });

  it("dissolves the art when the end is typed by hand", () => {
    expect(
      editedDateValue(
        { from: "2026-05-01", to: "2026-05-31", periodKind: "month" },
        "to",
        "2026-06-15",
        all,
        berlin
      )
    ).toEqual({ from: "2026-05-01", to: "2026-06-15", periodKind: undefined });
  });

  it("dissolves the art when the begin is cleared", () => {
    expect(
      editedDateValue(
        { from: "2026-05-01", to: "2026-05-31", periodKind: "month" },
        "from",
        null,
        all,
        berlin
      )
    ).toEqual({ from: undefined, to: "2026-05-31", periodKind: undefined });
  });

  it("is undefined once no bound is left", () => {
    expect(
      editedDateValue(
        { from: "2026-05-01", periodKind: "month" },
        "from",
        null,
        all,
        berlin
      )
    ).toBeUndefined();
  });
});

describe("editedInstantValue", () => {
  const all = periodKindsOf(["month", "termYear", "yearToDate"]);

  it("re-anchors a period on the date of a typed begin instant, keeping the art", () => {
    const edited = editedInstantValue(
      {
        from: "2026-05-01T00:00:00.000+02:00",
        to: "2026-05-31T23:59:00.000+02:00",
        periodKind: "month",
      },
      "from",
      "2026-03-15T09:00:00.000+01:00",
      all,
      berlin
    );
    expect(edited?.periodKind).toBe("month");
    // A whole month becomes 00:00 of its first day until 23:59 of its last in the zone, carried as UTC:
    // 01.03. 00:00 +01:00 is 28.02. 23:00Z, and 31.03. 23:59 +02:00 (after the DST switch) is 21:59Z.
    expect(edited?.from).toBe("2026-02-28T23:00:00.000Z");
    expect(edited?.to).toBe("2026-03-31T21:59:00.000Z");
  });

  it("dissolves the art when the end is typed by hand", () => {
    expect(
      editedInstantValue(
        {
          from: "2026-05-01T00:00:00.000+02:00",
          to: "2026-05-31T23:59:00.000+02:00",
          periodKind: "month",
        },
        "to",
        "2026-06-15T23:59:00.000+02:00",
        all,
        berlin
      )?.periodKind
    ).toBeUndefined();
  });
});

describe("a list's default art (calendar year)", () => {
  const yearKinds = periodKindsOf(["month", "year"]);
  const year = yearKinds.find((kind) => kind.id === "year")!;

  it("snaps a begin or an end typed into an empty filter to its calendar year", () => {
    for (const part of ["from", "to"] as const) {
      expect(
        editedDateValue(undefined, part, "2026-05-14", yearKinds, berlin, year)
      ).toEqual({ from: "2026-01-01", to: "2026-12-31", periodKind: "year" });
    }
  });

  it("moves the year with any date typed while it is in effect", () => {
    expect(
      editedDateValue(
        { from: "2026-01-01", to: "2026-12-31", periodKind: "year" },
        "to",
        "2027-03-01",
        yearKinds,
        berlin,
        year
      )
    ).toEqual({ from: "2027-01-01", to: "2027-12-31", periodKind: "year" });
  });

  it("leaves a free range and another art alone", () => {
    expect(
      editedDateValue(
        { from: "2026-01-01", to: "2026-12-31", periodKind: "custom" },
        "to",
        "2026-06-30",
        yearKinds,
        berlin,
        year
      )
    ).toMatchObject({ from: "2026-01-01", to: "2026-06-30" });
    expect(
      editedDateValue(
        { from: "2026-05-01", to: "2026-05-31", periodKind: "month" },
        "from",
        "2026-07-10",
        yearKinds,
        berlin,
        year
      )
    ).toEqual({ from: "2026-07-01", to: "2026-07-31", periodKind: "month" });
  });

  it("pages a calendar year by whole years and reads 01.01.–31.12. back as one", () => {
    const value = { from: "2026-01-01", to: "2026-12-31" };
    expect(pageablePeriodOf(value, yearKinds, berlin)?.kind.id).toBe("year");
    expect(steppedPeriodValue(value, -1, yearKinds, berlin)).toEqual({
      from: "2025-01-01",
      to: "2025-12-31",
      periodKind: "year",
    });
  });
});

describe("defaultFilterPeriodKindIds", () => {
  it("offers the calendar year only where the fiscal year differs from it", () => {
    expect(defaultFilterPeriodKindIds(berlin)).not.toContain("year");
    const november = { ...berlin, fiscalYearStartMonth: 11 };
    expect(
      periodKindsOf(defaultFilterPeriodKindIds(november), november).map(
        (kind) => kind.id
      )
    ).toEqual([
      "month",
      "year",
      "fiscalYear",
      "termThreeMonths",
      "termYear",
      "yearToDate",
      "calendarYearToDate",
      "fiscalYearToDate",
    ]);
  });

  it("leaves the list default unchanged where the fiscal year is the calendar year", () => {
    expect(
      periodKindsOf(defaultFilterPeriodKindIds(berlin), berlin).map(
        (kind) => kind.id
      )
    ).toEqual(["month", "termThreeMonths", "termYear", "yearToDate"]);
  });
});

describe("refreshedPeriodValues and the fiscal year", () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  const stored = {
    datum: {
      from: "2025-11-01",
      to: "2026-08-21",
      periodKind: "fiscalYearToDate",
    },
  };

  it("brings a stored fiscal year to date up to today", () => {
    vi.useFakeTimers().setSystemTime(new Date("2026-08-22T10:00:00.000Z"));
    const november = { ...berlin, fiscalYearStartMonth: 11 };
    expect(refreshedPeriodValues(stored, november).datum.to).toBe("2026-08-22");
  });

  it("leaves it as a plain range once the fiscal year is the calendar year again", () => {
    vi.useFakeTimers().setSystemTime(new Date("2026-08-22T10:00:00.000Z"));
    expect(refreshedPeriodValues(stored, berlin).datum.to).toBe("2026-08-21");
  });
});
