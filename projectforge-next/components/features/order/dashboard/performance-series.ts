import type { OrderDashboardData } from "@/lib/rs/order-dashboard";

/** One point of the performance chart: the cumulative amounts up to a period. */
export interface PerformanceRow {
  period: string;
  performance: number | null;
  invoiced: number | null;
  scheduled?: number;
}

/** The rows of the performance chart, the series aligned with the axis [labels] (`hours.periods`). */
export function performanceRows(
  labels: string[],
  data: Pick<OrderDashboardData, "performance" | "invoiced" | "scheduled">
): PerformanceRow[] {
  return labels.map((period, index) => {
    const row: PerformanceRow = {
      period,
      performance: data.performance[index] ?? null,
      invoiced: data.invoiced[index] ?? null,
    };
    if (data.scheduled) row.scheduled = data.scheduled[index];
    return row;
  });
}

/** Performed less invoiced today: positive if performed ahead of the invoices, negative if invoiced ahead. */
export function invoicingGap(
  data: Pick<OrderDashboardData, "performedSum" | "invoicedSum">
): number {
  return data.performedSum - data.invoicedSum;
}
