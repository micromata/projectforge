import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import { hoursOf } from "./hours-format";

/** One point of the burn-up chart. */
export interface BurnUpRow {
  period: string;
  /** Booked hours up to and including this period; null after today (the line ends there). */
  cumulative: number | null;
  /** The fill below the curve, split at the budget: up to it in the curve's colour… */
  withinBudget: number | null;
  /** …and above it in red (an area from the budget up, of no height where the curve is below it). */
  overBudget: number | null;
  /** The planned course (e.g. linear over the period of performance), absent without one. */
  ideal?: number | null;
}

/** The booked millis of the persons summed up per period and cumulated, for [burnUpRows]. */
export function cumulativeOfUsers(data: TimesheetDashboardData): number[] {
  const totals = data.periods.map((_, index) =>
    data.users.reduce((acc, user) => acc + user.byPeriod[index], 0)
  );
  return totals.reduce<number[]>(
    (acc, total) => [...acc, (acc.at(-1) ?? 0) + total],
    []
  );
}

/**
 * The rows of the burn-up chart: per period (its axis [labels]) the cumulative booked hours against [budgetHours],
 * and the planned course [idealMillis] if given. All series are aligned with the labels.
 */
export function burnUpRows(
  labels: string[],
  cumulativeMillis: readonly (number | null)[],
  budgetHours: number,
  idealMillis?: readonly (number | null)[] | null
): BurnUpRow[] {
  return labels.map((period, index) => {
    const millis = cumulativeMillis[index];
    const hours = millis == null ? null : hoursOf(millis);
    const row: BurnUpRow = {
      period,
      cumulative: hours,
      withinBudget: hours == null ? null : Math.min(hours, budgetHours),
      overBudget: hours == null ? null : Math.max(hours, budgetHours),
    };
    if (idealMillis) {
      const ideal = idealMillis[index];
      row.ideal = ideal == null ? null : hoursOf(ideal);
    }
    return row;
  });
}

/**
 * Where the line's colour switches to red: the budget's position within the line's own height (its bounding box, from
 * the highest value at 0 to the lowest at 1), the offset of a vertical gradient's hard stop. Null if the line doesn't
 * rise above the budget — or has no height, which leaves no bounding box to stretch a gradient over.
 */
export function overBudgetStop(
  rows: BurnUpRow[],
  budgetHours: number
): number | null {
  const values = rows
    .map((row) => row.cumulative)
    .filter((value): value is number => value != null);
  if (values.length === 0) return null;
  const top = Math.max(...values);
  const bottom = Math.min(...values);
  return top > budgetHours && top > bottom
    ? (top - budgetHours) / (top - bottom)
    : null;
}
