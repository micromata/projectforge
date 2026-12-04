import { todayOf } from "./user-zone";
import {
  endOfMonth,
  endOfWeek,
  firstOfMonth,
  firstOfWeek,
  isEarlierInYear,
  isoOfParts,
  partsOf,
  plusDays,
  plusMonths,
  plusYears,
  withYear,
} from "./date-period-math";
import type { PeriodKind, PeriodKindId } from "./date-period";
import type { FormatContext } from "./format";

/**
 * The kinds a period can be given as — the registry ./date-period.ts hands out.
 *
 * Three flavours, and they differ only in what their own `beginOf` and `endOf` do (see [PeriodKind]):
 *
 * - **calendar-aligned** (`month`): the begin snaps to the section's first day and the end is its last,
 *   so "Monat" is 01.03.–31.03. and is named "März 2026". That is what a list filter asks for — "welcher
 *   Monat?" — and what Wicket's `QuickSelectPanel` offers.
 * - **terms** (`term*`): a length measured off the begin as it was given, `begin + length - 1 day`, so
 *   "Monat" from the 15th ends on the 14th. That is what a Leistungszeitraum is.
 * - **until today** (`yearToDate`): the begin as it was given, the end today, paged in whole years. The
 *   business year up to now, against the same window a year back.
 *
 * The fiscal year (`fiscalYear`) is calendar-aligned too, only to the company's start month, and so are the
 * calendar and the fiscal year up to today (`calendarYearToDate`, `fiscalYearToDate`): like `yearToDate`, but
 * with the begin snapped to the start of the year. They exist only where that month is not January: otherwise
 * they *are* the calendar year, and no surface offers them (see [isFiscalYearDifferent]).
 *
 * The two meanings of "Monat" are both right, each for its own surface, which is why they are two kinds
 * rather than one with a switch: a field offers the ids that make sense there, and nothing has to be
 * told which flavour it is dealing with.
 */

/**
 * Calendar-aligned week: the begin snaps to the user's own first weekday (`weekStartsOn`, Monday
 * where unset), the end is six days on, and one click pages a whole week. That is what a list filter
 * asks for — "welche Woche?" — and it lines up with the list's KW column, unlike the `termWeek` term
 * (rolling seven days off the begin) which is a Leistungszeitraum. Wicket's `QuickSelectWeekPanel`.
 */
const WEEK: PeriodKind = {
  id: "week",
  labelKey: "calendar.week",
  shortLabelKey: "duration.short.week",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousWeek",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentWeek",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextWeek",
  beginOf: (iso, ctx) => firstOfWeek(iso, ctx.weekStartsOn),
  endOf: (iso, ctx) => endOfWeek(iso, ctx.weekStartsOn),
  shift: (iso, steps, ctx) => firstOfWeek(iso, ctx.weekStartsOn, steps),
};

const MONTH: PeriodKind = {
  id: "month",
  labelKey: "calendar.month",
  shortLabelKey: "duration.short.month",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousMonth",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentMonth",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextMonth",
  beginOf: (iso) => firstOfMonth(iso),
  endOf: (iso) => endOfMonth(iso),
  shift: (iso, steps) => firstOfMonth(iso, steps),
};

/**
 * Calendar-aligned quarter: 01.01.–31.03., 01.04.–30.06. and so on, paged a quarter at a time — "welches
 * Quartal?" of the team vacation calendar, where the `termThreeMonths` term would run from whatever begin
 * was typed.
 */
const QUARTER: PeriodKind = {
  id: "quarter",
  labelKey: "calendar.quarter",
  shortLabelKey: "duration.short.quarter",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousQuarter",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentQuarter",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextQuarter",
  beginOf: (iso) => firstOfQuarter(iso),
  endOf: (iso) => endOfMonth(firstOfMonth(firstOfQuarter(iso), 2)),
  shift: (iso, steps) => firstOfMonth(firstOfQuarter(iso), 3 * steps),
};

function firstOfQuarter(iso: string): string {
  const { year, month } = partsOf(iso);
  return isoOfParts(year, month - ((month - 1) % 3), 1);
}

/**
 * Calendar-aligned year: 01.01.–31.12. of the year a date falls in, paged a whole year at a time — "welches
 * Jahr?" of a list, where the `termYear` term would run twelve months from whatever begin was typed.
 */
const YEAR: PeriodKind = {
  id: "year",
  labelKey: "calendar.calendarYear",
  shortLabelKey: "duration.short.year",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousCalendarYear",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentCalendarYear",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextCalendarYear",
  beginOf: (iso) => isoOfParts(partsOf(iso).year, 1, 1),
  endOf: (iso) => isoOfParts(partsOf(iso).year, 12, 31),
  shift: (iso, steps) => isoOfParts(partsOf(iso).year + steps, 1, 1),
};

/**
 * The month (1-12) the company's fiscal year begins with; 1 (the calendar year) where the server sends none or
 * one out of range.
 */
export function fiscalYearStartMonthOf(ctx: FormatContext): number {
  const month = ctx.fiscalYearStartMonth;
  return month != null && Number.isInteger(month) && month >= 1 && month <= 12
    ? month
    : 1;
}

/**
 * Whether the fiscal year differs from the calendar year. Only then is there anything to tell apart: a
 * fiscal year beginning in January is not shown as a fiscal year anywhere.
 */
export function isFiscalYearDifferent(ctx: FormatContext): boolean {
  return fiscalYearStartMonthOf(ctx) !== 1;
}

/** First day of the fiscal year `iso` falls in, `steps` fiscal years on. */
function firstOfFiscalYear(iso: string, ctx: FormatContext, steps = 0): string {
  const start = fiscalYearStartMonthOf(ctx);
  const { year, month } = partsOf(iso);
  return isoOfParts((month >= start ? year : year - 1) + steps, start, 1);
}

/**
 * Fiscal-year-aligned year: with a fiscal year beginning in November 01.11.–31.10., paged a whole fiscal year
 * at a time — "welches Geschäftsjahr?" of an invoice list or of the accounting records (BWA). Offered only
 * where the fiscal year is not the calendar year (see [isFiscalYearDifferent]).
 */
const FISCAL_YEAR: PeriodKind = {
  id: "fiscalYear",
  labelKey: "calendar.fiscalYear",
  shortLabelKey: "calendar.short.fiscalYear",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousFiscalYear",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentFiscalYear",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextFiscalYear",
  beginOf: (iso, ctx) => firstOfFiscalYear(iso, ctx),
  endOf: (iso, ctx) => plusDays(firstOfFiscalYear(iso, ctx, 1), -1),
  shift: (iso, steps, ctx) => firstOfFiscalYear(iso, ctx, steps),
};

/**
 * From the day the user entered up to today, paged in whole years.
 *
 * The anchor is **not** snapped: whatever begin stands in the two boxes is where the year starts — 01.11.
 * entered means 01.11. Only with both boxes empty is the start of the configured fiscal year taken (the
 * calendar year where none is configured).
 *
 * The end is today's day and month in whichever year lands inside `[anchor, anchor + 1 year)`. One click
 * on the arrow therefore only moves the anchor a year, and the end follows by itself: 01.11.2025–heute
 * becomes 01.11.2024–heute-vor-einem-Jahr, which is the comparison this kind exists for. Nothing has to
 * be remembered for that, and there is no second rule for "the current one".
 */
const YEAR_TO_DATE: PeriodKind = {
  id: "yearToDate",
  labelKey: "calendar.yearToDate",
  shortLabelKey: "calendar.short.yearToDate",
  tooltipPreviousKey: "calendar.quickselect.tooltip.selectPreviousYearToDate",
  tooltipCurrentKey: "calendar.quickselect.tooltip.selectCurrentYearToDate",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextYearToDate",
  // Its end moves with the calendar, so a pair of dates can never prove this kind was meant — it is
  // stored instead (see `periodOfBounds` and MagicFilterEntry.Value.periodKind).
  dependsOnToday: true,
  beginOf: (iso) => {
    const { year, month, day } = partsOf(iso);
    return isoOfParts(year, month, day);
  },
  endOf: (iso, ctx) => endUpToToday(iso, ctx),
  shift: (iso, steps) => plusYears(iso, steps),
  // With both boxes empty there is no anchor to take: the fiscal year up to today, which is the calendar
  // year where the company configured no other start month.
  currentAnchor: (ctx) => firstOfFiscalYear(todayOf(ctx), ctx),
};

/**
 * The calendar year up to today: 01.01. of the year, the end today's day in it, paged in whole calendar
 * years — 01.01.2026–22.08.2026 against 01.01.2025–22.08.2025. Unlike `yearToDate` the begin snaps to the
 * 1st of January. Offered only where the fiscal year is not the calendar year (see [isFiscalYearDifferent]):
 * otherwise it is what `yearToDate` already is with both boxes empty.
 */
const CALENDAR_YEAR_TO_DATE: PeriodKind = {
  id: "calendarYearToDate",
  labelKey: "calendar.calendarYearToDate",
  shortLabelKey: "calendar.short.calendarYearToDate",
  tooltipPreviousKey:
    "calendar.quickselect.tooltip.selectPreviousCalendarYearToDate",
  tooltipCurrentKey:
    "calendar.quickselect.tooltip.selectCurrentCalendarYearToDate",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextCalendarYearToDate",
  dependsOnToday: true,
  beginOf: (iso) => isoOfParts(partsOf(iso).year, 1, 1),
  endOf: (iso, ctx) => endUpToToday(iso, ctx),
  shift: (iso, steps) => isoOfParts(partsOf(iso).year + steps, 1, 1),
};

/**
 * The fiscal year up to today: with a fiscal year beginning in November 01.11.2025–22.08.2026 against
 * 01.11.2024–22.08.2025, the begin snapped to the start of the fiscal year a date lies in. Offered only where
 * the fiscal year is not the calendar year (see [isFiscalYearDifferent]).
 */
const FISCAL_YEAR_TO_DATE: PeriodKind = {
  id: "fiscalYearToDate",
  labelKey: "calendar.fiscalYearToDate",
  shortLabelKey: "calendar.short.fiscalYearToDate",
  tooltipPreviousKey:
    "calendar.quickselect.tooltip.selectPreviousFiscalYearToDate",
  tooltipCurrentKey:
    "calendar.quickselect.tooltip.selectCurrentFiscalYearToDate",
  tooltipNextKey: "calendar.quickselect.tooltip.selectNextFiscalYearToDate",
  dependsOnToday: true,
  beginOf: (iso, ctx) => firstOfFiscalYear(iso, ctx),
  endOf: (iso, ctx) => endUpToToday(iso, ctx),
  shift: (iso, steps, ctx) => firstOfFiscalYear(iso, ctx, steps),
};

/**
 * The end of a period "up to today" beginning on `anchor`: today's day and month in whichever year lands
 * inside `[anchor, anchor + 1 year)`.
 */
function endUpToToday(anchor: string, ctx: FormatContext): string {
  const today = todayOf(ctx);
  const { year } = partsOf(anchor);
  return withYear(today, isEarlierInYear(today, anchor) ? year + 1 : year);
}

/**
 * One term: `begin + months + days - 1`, the begin left where it is.
 *
 * `termThreeMonths`, not "quarter": a Quartal is January to March, while this is three months from
 * wherever the term begins. Paging moves the begin by the same length, so the period stays the term it
 * is — not reversible at a month's end (31.01. one on is 28.02., one back from there 28.01.), which is
 * what `LocalDate.plusMonths` does and therefore what the backend stored a moment earlier.
 */
function term(
  id: PeriodKindId,
  labelKey: string,
  shortLabelKey: string,
  { months = 0, days = 0, labelArg }: TermLength
): PeriodKind {
  return {
    id,
    labelKey,
    shortLabelKey,
    labelArg,
    // No "current term": "die aktuelle Woche" is nothing one does to an agreed period of performance,
    // so the stepper offers no such button there (see [PeriodStepper]).
    tooltipPreviousKey: "duration.previous",
    tooltipNextKey: "duration.next",
    beginOf: (iso) => {
      const { year, month, day } = partsOf(iso);
      return isoOfParts(year, month, day);
    },
    endOf: (iso) => plusDays(plusMonths(iso, months), days - 1),
    shift: (iso, steps) =>
      plusDays(plusMonths(iso, months * steps), days * steps),
  };
}

interface TermLength {
  /** Whole months of the length; a year is twelve of them, one code path. */
  months?: number;
  /** Whole days on top of the months. */
  days?: number;
  /** Fills the `{arg0}` of a counted name ("3 Monate"), where the key is one. */
  labelArg?: number;
}

/** The terms, shortest first — the order a picker offers them in. */
export const TERM_KINDS: readonly PeriodKind[] = [
  term("termWeek", "calendar.week", "duration.short.week", { days: 7 }),
  term("termMonth", "calendar.month", "duration.short.month", { months: 1 }),
  term("termThreeMonths", "duration.months", "duration.short.months", {
    months: 3,
    labelArg: 3,
  }),
  term("termYear", "calendar.year", "duration.short.year", { months: 12 }),
];

/**
 * Every kind there is, and this is the order every picker offers its own selection in (see
 * [periodKindsOf]): the calendar week, month, quarter and year, the fiscal year, then the terms rising in length, and
 * the kinds up to today last ("Jahr bis heute", then the calendar and the fiscal year up to today) — they are the
 * year again, only ending today, so they read as the entries below "Jahr" rather than between the lengths.
 */
export const PERIOD_KINDS: readonly PeriodKind[] = [
  WEEK,
  MONTH,
  QUARTER,
  // Before the terms: 01.01.–31.12. reads as the calendar year, not as twelve months from the 1st.
  YEAR,
  // Before the terms as well: 01.11.–31.10. reads as the fiscal year, not as twelve months from the 1st.
  FISCAL_YEAR,
  ...TERM_KINDS,
  YEAR_TO_DATE,
  CALENDAR_YEAR_TO_DATE,
  FISCAL_YEAR_TO_DATE,
];

/**
 * The kinds that exist only where the fiscal year is not the calendar year: otherwise they are the calendar
 * year again (see [periodKindsOf]).
 */
export const FISCAL_YEAR_ONLY_KIND_IDS: readonly PeriodKindId[] = [
  "fiscalYear",
  "calendarYearToDate",
  "fiscalYearToDate",
];
