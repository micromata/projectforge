import type { FormatContext } from "@/lib/format";
import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import { formatPeriod, hoursOf } from "./dashboard-format";

/** One point of the burn-up chart. */
export interface BurnUpRow {
  period: string;
  /** Booked hours up to and including this period. */
  cumulative: number;
  /** The fill below the curve, split at the budget: up to it in the curve's colour… */
  withinBudget: number;
  /** …and above it in red (an area from the budget up, of no height where the curve is below it). */
  overBudget: number;
}

/** The cumulative booked hours per period of the filtered sheets, against [budgetHours]. */
export function burnUpRows(
  data: TimesheetDashboardData,
  budgetHours: number,
  ctx: FormatContext
): BurnUpRow[] {
  const totals = data.periods.map((_, index) =>
    data.users.reduce((acc, user) => acc + user.byPeriod[index], 0)
  );
  const cumulative = totals.reduce<number[]>(
    (acc, total) => [...acc, (acc.at(-1) ?? 0) + total],
    []
  );
  return data.periods.map((period, index) => {
    const hours = hoursOf(cumulative[index]);
    return {
      period: formatPeriod(period, data.granularity, ctx),
      cumulative: hours,
      withinBudget: Math.min(hours, budgetHours),
      overBudget: Math.max(hours, budgetHours),
    };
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
  const values = rows.map((row) => row.cumulative);
  const top = Math.max(...values);
  const bottom = Math.min(...values);
  return top > budgetHours && top > bottom
    ? (top - budgetHours) / (top - bottom)
    : null;
}
