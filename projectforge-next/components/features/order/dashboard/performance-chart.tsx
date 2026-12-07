"use client";

import { useMemo } from "react";
import { CartesianGrid, ComposedChart, Line, XAxis, YAxis } from "recharts";
import { useTranslations } from "next-intl";
import {
  ChartContainer,
  ChartLegend,
  type ChartConfig,
} from "@/components/ui/chart";
import { ChartValueTooltip } from "@/components/shared/chart/chart-value-tooltip";
import { SeriesLegendContent } from "@/components/shared/chart/series-legend-content";
import { useFormatContext } from "@/hooks/use-format";
import { formatCurrency } from "@/lib/format";
import { niceScale } from "@/lib/chart-scale";
import { CHART_ROLE } from "@/lib/charts/roles";
import type { OrderDashboardData } from "@/lib/rs/order-dashboard";
import { performanceRows } from "./performance-series";

/**
 * The performance status of the order (its value × the share of the ordered hours booked) against what was invoiced
 * and the payment schedule, each summed up over the periods. Where the performance line runs above the invoiced one,
 * work is done that isn't invoiced yet; below it, the invoices are ahead of the work.
 */
export function PerformanceChart({
  data,
  labels,
  className,
}: {
  data: OrderDashboardData;
  /** The axis labels of `data.hours.periods`. */
  labels: string[];
  className?: string;
}) {
  const t = useTranslations();
  const ctx = useFormatContext();
  const hasSchedule = data.scheduled != null;
  const config: ChartConfig = useMemo(() => {
    const result: ChartConfig = {
      performance: {
        label: t("fibu.auftrag.dashboard.performedSum"),
        color: CHART_ROLE.actual,
      },
      invoiced: {
        label: t("fibu.title.fakturiert"),
        color: "var(--chart-series-2)",
      },
    };
    if (hasSchedule)
      result.scheduled = {
        label: t("fibu.auftrag.paymentschedule._"),
        color: CHART_ROLE.neutral,
      };
    return result;
  }, [t, hasSchedule]);
  const rows = useMemo(() => performanceRows(labels, data), [labels, data]);
  const scale = useMemo(
    () =>
      niceScale([
        ...rows.flatMap((row) => [
          row.performance ?? 0,
          row.invoiced ?? 0,
          row.scheduled ?? 0,
        ]),
        data.commissionedNetSum,
      ]),
    [rows, data.commissionedNetSum]
  );
  return (
    <ChartContainer
      config={config}
      className={className}
      role="img"
      aria-label={t("fibu.auftrag.dashboard.performance")}
    >
      <ComposedChart data={rows} margin={{ left: 4, right: 12, top: 8 }}>
        <CartesianGrid
          vertical={false}
          stroke="var(--muted-foreground)"
          strokeOpacity={0.35}
        />
        <XAxis
          dataKey="period"
          tickLine={false}
          axisLine={false}
          tickMargin={8}
        />
        <YAxis
          width={72}
          tickLine={false}
          axisLine={false}
          domain={scale.domain}
          ticks={scale.ticks}
          tickFormatter={(value) => formatCurrency(value, ctx, 0)}
        />
        <ChartValueTooltip
          config={config}
          formatValue={(value) => formatCurrency(value, ctx)}
        />
        <ChartLegend content={<SeriesLegendContent config={config} />} />
        <Line
          dataKey="performance"
          type="linear"
          stroke="var(--color-performance)"
          strokeWidth={2}
          dot={false}
          isAnimationActive={false}
        />
        <Line
          dataKey="invoiced"
          type="stepAfter"
          stroke="var(--color-invoiced)"
          strokeWidth={2}
          dot={false}
          isAnimationActive={false}
        />
        {hasSchedule && (
          <Line
            dataKey="scheduled"
            type="stepAfter"
            stroke="var(--color-scheduled)"
            strokeDasharray="6 4"
            strokeWidth={1.5}
            dot={false}
            isAnimationActive={false}
          />
        )}
      </ComposedChart>
    </ChartContainer>
  );
}
