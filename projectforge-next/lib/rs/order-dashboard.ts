/**
 * The statistics tab of a single order (`OrderEntityRest.dashboard`, `OrderDashboard` there): the hours on the
 * positions' structure elements against the ordered person days, the performance status against the invoices and
 * the payment schedule, the invoicing per month. Amounts in the order's currency, durations in millis.
 */

import { request } from "./client";
import type { TimesheetDashboardData } from "./timesheet";

/** One position of the order's statistics. */
export interface OrderDashboardPosition {
  id: number;
  number?: number | null;
  title?: string | null;
  /** Translated. */
  status: string;
  taskId?: number | null;
  taskTitle?: string | null;
  personDays?: number | null;
  /** The booked millis of its structure element (shared with the other positions on it). */
  bookedMillis: number;
  budgetMillis?: number | null;
  /** The numbers of the other positions on the same structure element. */
  sharedWith: number[];
  netSum: number;
  commissionedNetSum: number;
  invoicedSum: number;
  notYetInvoicedSum: number;
  performedSum: number;
  measurable: boolean;
}

/** Every series aligned with `hours.periods`, `months` with `hours.months`; null entries after today. */
export interface OrderDashboardData {
  hours: TimesheetDashboardData;
  hoursComplete: boolean;
  budgetMillis?: number | null;
  personDaysWithoutTask: number;
  cumulativeMillis: (number | null)[];
  idealMillis?: (number | null)[] | null;
  forecastDay?: string | null;
  periodOfPerformanceBegin?: string | null;
  periodOfPerformanceEnd?: string | null;
  elapsedPercent?: number | null;
  commissionedNetSum: number;
  invoicedSum: number;
  notYetInvoicedSum: number;
  performedSum: number;
  measurableNetSum: number;
  performance: (number | null)[];
  invoiced: (number | null)[];
  scheduled?: number[] | null;
  unscheduledSum: number;
  months: { invoiced: number; forecast: number }[];
  positions: OrderDashboardPosition[];
}

/** The statistics of the saved order [id]; the time sheets the user may see only. */
export function fetchOrderDashboard(
  id: number,
  signal?: AbortSignal
): Promise<OrderDashboardData> {
  return request<OrderDashboardData>(
    `/rs/order/dashboard/${id}`,
    { method: "GET" },
    signal
  );
}
