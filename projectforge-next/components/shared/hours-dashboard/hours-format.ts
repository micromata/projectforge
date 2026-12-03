import {
  formatDayMonth,
  formatNumber,
  formatYearMonthShort,
  type FormatContext,
} from "@/lib/format";
import { CHART_ROLE } from "@/lib/charts/roles";
import type {
  TimesheetDashboardData,
  TimesheetDashboardPeriod,
} from "@/lib/rs/timesheet";

/** Millis of one hour. */
export const HOUR_MILLIS = 3_600_000;

/** Hours of a person day (`DateTimeFormatter.DEFAULT_HOURS_OF_DAY` of the backend). */
export const HOURS_PER_PERSON_DAY = 8;

/** Millis as decimal hours, e.g. "12,5 h". */
export function formatHours(
  millis: number,
  ctx: FormatContext,
  fractionDigits = 1
): string {
  return `${formatNumber(millis / HOUR_MILLIS, ctx, fractionDigits)} h`;
}

/** Millis as hours without a unit, for an axis. */
export function hoursOf(millis: number): number {
  return millis / HOUR_MILLIS;
}

/** The share of [part] in [total] as a whole percentage, e.g. "23 %". */
export function formatShare(
  part: number,
  total: number,
  ctx: FormatContext
): string {
  if (total <= 0) return "";
  return `${formatNumber((100 * part) / total, ctx, 0)} %`;
}

/** The axis label of a period of the given step: day and month, the week's label, or the short month. */
export function formatPeriod(
  period: TimesheetDashboardPeriod,
  granularity: TimesheetDashboardData["granularity"],
  ctx: FormatContext
): string {
  if (granularity === "WEEK" && period.label) return period.label;
  if (granularity === "MONTH") return formatYearMonthShort(period.start, ctx);
  return formatDayMonth(period.start, ctx);
}

/** The last day of a period, `yyyy-MM-dd` (the day before the next period would start). */
export function periodEnd(
  start: string,
  granularity: TimesheetDashboardData["granularity"]
): string {
  const [year, month, day] = start.split("-").map(Number);
  const date = new Date(Date.UTC(year, month - 1, day));
  if (granularity === "DAY") return start;
  if (granularity === "WEEK") date.setUTCDate(date.getUTCDate() + 6);
  else {
    date.setUTCMonth(date.getUTCMonth() + 1);
    date.setUTCDate(0);
  }
  return date.toISOString().slice(0, 10);
}

/**
 * The colours of the persons in the stacked chart, the most booked first; the rest are "others" in the neutral
 * colour. Six distinct ones: the categorical series and two further chart tokens.
 */
export const PERSON_PALETTE = [
  "var(--chart-series-1)",
  "var(--chart-series-2)",
  "var(--chart-series-3)",
  "var(--chart-series-4)",
  "var(--chart-1)",
  "var(--chart-2)",
];

export const OTHERS_COLOR = CHART_ROLE.neutral;
