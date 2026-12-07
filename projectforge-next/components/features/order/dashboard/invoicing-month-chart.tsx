"use client";

import { useMemo } from "react";
import { Bar, BarChart, CartesianGrid, XAxis, YAxis } from "recharts";
import { useTranslations } from "next-intl";
import {
  ChartContainer,
  ChartLegend,
  type ChartConfig,
} from "@/components/ui/chart";
import { ChartValueTooltip } from "@/components/shared/chart/chart-value-tooltip";
import { SeriesLegendContent } from "@/components/shared/chart/series-legend-content";
import { useFormatContext } from "@/hooks/use-format";
import { formatCurrency, formatYearMonthShort } from "@/lib/format";
import { niceScale } from "@/lib/chart-scale";
import { CHART_BAR_FILL_OPACITY } from "@/lib/charts/series";
import { CHART_ROLE } from "@/lib/charts/roles";
import type { OrderDashboardData } from "@/lib/rs/order-dashboard";

/**
 * Invoiced per month (by invoice date) and, stacked on it, what the forecast expects to be invoiced in that month
 * (weighted by the probability, as in the forecast tab).
 */
export function InvoicingMonthChart({
  data,
  className,
}: {
  data: OrderDashboardData;
  className?: string;
}) {
  const t = useTranslations();
  const ctx = useFormatContext();
  const config: ChartConfig = useMemo(
    () => ({
      invoiced: {
        label: t("fibu.title.fakturiert"),
        color: CHART_ROLE.positive,
      },
      forecast: {
        label: t("fibu.auftrag.forecast._"),
        color: "var(--chart-series-2)",
      },
    }),
    [t]
  );
  const rows = useMemo(
    () =>
      data.hours.months.map((month, index) => ({
        month: formatYearMonthShort(month.start, ctx),
        invoiced: data.months[index]?.invoiced ?? 0,
        forecast: data.months[index]?.forecast ?? 0,
      })),
    [data, ctx]
  );
  const scale = useMemo(
    () => niceScale(rows.map((row) => row.invoiced + row.forecast)),
    [rows]
  );
  return (
    <ChartContainer
      config={config}
      className={className}
      role="img"
      aria-label={t("fibu.auftrag.dashboard.invoicingByMonth")}
    >
      <BarChart data={rows} margin={{ left: 4, right: 12, top: 8 }}>
        <CartesianGrid
          vertical={false}
          stroke="var(--muted-foreground)"
          strokeOpacity={0.35}
        />
        <XAxis
          dataKey="month"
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
        <Bar
          dataKey="invoiced"
          stackId="amount"
          fill="var(--color-invoiced)"
          isAnimationActive={false}
        />
        <Bar
          dataKey="forecast"
          stackId="amount"
          fill="var(--color-forecast)"
          fillOpacity={CHART_BAR_FILL_OPACITY * 3}
          stroke="var(--color-forecast)"
          isAnimationActive={false}
        />
      </BarChart>
    </ChartContainer>
  );
}
