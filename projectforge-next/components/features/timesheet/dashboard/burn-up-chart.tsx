"use client";

import { useId, useMemo } from "react";
import {
  Area,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceLine,
  XAxis,
  YAxis,
} from "recharts";
import { useTranslations } from "next-intl";
import { ChartContainer, type ChartConfig } from "@/components/ui/chart";
import { ChartValueTooltip } from "@/components/shared/chart/chart-value-tooltip";
import { useFormatContext } from "@/hooks/use-format";
import { formatNumber } from "@/lib/format";
import { niceScale } from "@/lib/chart-scale";
import { CHART_AREA_FILL_OPACITY, CHART_ROLE } from "@/lib/charts/roles";
import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import { burnUpRows, overBudgetStop } from "./burn-up-series";
import { HOUR_MILLIS, formatHours, hoursOf } from "./dashboard-format";

/**
 * The booked hours summed up over the periods against the budget of the filtered task, as a line: where the curve
 * meets the budget line, the budget is used up; above it the curve and the area below it are red. Only for a list that
 * holds all sheets of the task (`budget.complete`), as the curve of a part of them says nothing about the budget.
 */
export function BurnUpChart({
  data,
  budgetMillis,
  className,
}: {
  data: TimesheetDashboardData;
  budgetMillis: number;
  className?: string;
}) {
  const t = useTranslations("timesheet.dashboard");
  const ctx = useFormatContext();
  const config: ChartConfig = useMemo(
    () => ({
      cumulative: { label: t("cumulative"), color: CHART_ROLE.actual },
    }),
    [t]
  );
  const budget = hoursOf(budgetMillis);
  const rows = useMemo(
    () => burnUpRows(data, budget, ctx),
    [data, budget, ctx]
  );
  // The line turns red where it crosses the budget (a gradient with a hard stop, see overBudgetStop).
  const gradientId = `burnUp${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  const overStop = overBudgetStop(rows, budget);
  const scale = useMemo(
    () => niceScale([...rows.map((row) => row.cumulative), budget]),
    [rows, budget]
  );
  return (
    <ChartContainer
      config={config}
      className={className}
      role="img"
      aria-label={t("burnUp")}
    >
      <ComposedChart data={rows} margin={{ left: 4, right: 12, top: 16 }}>
        {overStop != null && (
          <defs>
            <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
              <stop offset={0} style={{ stopColor: CHART_ROLE.deficit }} />
              <stop
                offset={overStop}
                style={{ stopColor: CHART_ROLE.deficit }}
              />
              <stop
                offset={overStop}
                style={{ stopColor: "var(--color-cumulative)" }}
              />
              <stop
                offset={1}
                style={{ stopColor: "var(--color-cumulative)" }}
              />
            </linearGradient>
          </defs>
        )}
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
          width={56}
          tickLine={false}
          axisLine={false}
          domain={scale.domain}
          ticks={scale.ticks}
          tickFormatter={(value) => formatNumber(value, ctx, 0)}
        />
        <ChartValueTooltip
          config={config}
          formatValue={(value) => formatHours(value * HOUR_MILLIS, ctx)}
        />
        <ReferenceLine
          y={budget}
          stroke={CHART_ROLE.target}
          strokeDasharray="6 4"
          label={{
            value: `${t("budget")}: ${formatHours(budgetMillis, ctx, 0)}`,
            position: "insideTopLeft",
            fill: "var(--muted-foreground)",
            fontSize: 12,
          }}
        />
        <Area
          dataKey="withinBudget"
          type="linear"
          stroke="none"
          fill="var(--color-cumulative)"
          fillOpacity={CHART_AREA_FILL_OPACITY}
          legendType="none"
          tooltipType="none"
          activeDot={false}
          isAnimationActive={false}
        />
        {/* Between the budget and the curve where the curve is above it; nothing where it is below. */}
        <Area
          dataKey="overBudget"
          type="linear"
          baseValue={budget}
          stroke="none"
          fill={CHART_ROLE.deficit}
          fillOpacity={0.25}
          legendType="none"
          tooltipType="none"
          activeDot={false}
          isAnimationActive={false}
        />
        <Line
          dataKey="cumulative"
          type="linear"
          stroke={
            overStop != null ? `url(#${gradientId})` : "var(--color-cumulative)"
          }
          strokeWidth={2}
          dot={false}
          isAnimationActive={false}
        />
      </ComposedChart>
    </ChartContainer>
  );
}
