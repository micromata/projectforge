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
import { overBudgetGradient } from "./burn-up-gradient";
import { burnUpRows, overBudgetStop } from "./burn-up-series";
import { HOUR_MILLIS, formatHours, hoursOf } from "./hours-format";

/**
 * The booked hours summed up over the periods against a budget, as a line: where the curve meets the budget line, the
 * budget is used up; above it the curve and the area below it are red. Optionally with the planned course as a dashed
 * line (e.g. linear over an order's period of performance). Only for the sheets of all the budget covers, as the curve
 * of a part of them says nothing about the budget.
 */
export function BurnUpChart({
  labels,
  cumulativeMillis,
  budgetMillis,
  idealMillis,
  className,
}: {
  /** The axis labels of the periods. */
  labels: string[];
  /** The booked millis up to and including each period, null after today. */
  cumulativeMillis: readonly (number | null)[];
  budgetMillis: number;
  /** The planned millis up to each period, aligned with [labels]. */
  idealMillis?: readonly (number | null)[] | null;
  className?: string;
}) {
  const t = useTranslations("hoursDashboard");
  const ctx = useFormatContext();
  const config: ChartConfig = useMemo(
    () => ({
      cumulative: { label: t("cumulative"), color: CHART_ROLE.actual },
      ideal: { label: t("ideal"), color: CHART_ROLE.neutral },
    }),
    [t]
  );
  const budget = hoursOf(budgetMillis);
  const rows = useMemo(
    () => burnUpRows(labels, cumulativeMillis, budget, idealMillis),
    [labels, cumulativeMillis, budget, idealMillis]
  );
  // The line turns red where it crosses the budget (a gradient with a hard stop, see overBudgetStop).
  const gradientId = `burnUp${useId().replace(/[^a-zA-Z0-9]/g, "")}`;
  const overStop = overBudgetStop(rows, budget);
  const scale = useMemo(
    () =>
      niceScale([
        ...rows.flatMap((row) => [row.cumulative ?? 0, row.ideal ?? 0]),
        budget,
      ]),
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
        {overStop != null && overBudgetGradient(gradientId, overStop)}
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
        {idealMillis && (
          <Line
            dataKey="ideal"
            type="linear"
            stroke="var(--color-ideal)"
            strokeDasharray="3 3"
            strokeWidth={1.5}
            dot={false}
            connectNulls
            isAnimationActive={false}
          />
        )}
      </ComposedChart>
    </ChartContainer>
  );
}
