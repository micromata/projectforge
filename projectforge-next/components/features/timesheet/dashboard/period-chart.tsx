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
import { formatNumber } from "@/lib/format";
import { niceScale } from "@/lib/chart-scale";
import { seriesKey } from "@/lib/charts/series";
import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import {
  HOUR_MILLIS,
  OTHERS_COLOR,
  PERSON_PALETTE,
  formatHours,
  formatPeriod,
  hoursOf,
} from "./dashboard-format";

/** The key of the summed-up rest of the persons. */
const OTHERS_KEY = "others";

/**
 * Hours per period (day, week or month, as the backend chose by the span), stacked by person: the most booked ones
 * each in a colour of their own, the rest summed up as "others".
 */
export function PeriodChart({
  data,
  className,
}: {
  data: TimesheetDashboardData;
  className?: string;
}) {
  const t = useTranslations("timesheet.dashboard");
  const ctx = useFormatContext();
  const shown = data.users.slice(0, PERSON_PALETTE.length);
  const rest = data.users.slice(PERSON_PALETTE.length);
  const config = useMemo(() => {
    const result: ChartConfig = {};
    shown.forEach((user, index) => {
      result[seriesKey(index)] = {
        label: user.name,
        color: PERSON_PALETTE[index],
      };
    });
    if (rest.length > 0)
      result[OTHERS_KEY] = { label: t("others"), color: OTHERS_COLOR };
    return result;
  }, [shown, rest.length, t]);
  const rows = useMemo(
    () =>
      data.periods.map((period, index) => {
        const row: Record<string, string | number> = {
          period: formatPeriod(period, data.granularity, ctx),
        };
        shown.forEach((user, userIndex) => {
          row[seriesKey(userIndex)] = hoursOf(user.byPeriod[index]);
        });
        if (rest.length > 0)
          row[OTHERS_KEY] = hoursOf(
            rest.reduce((sum, user) => sum + user.byPeriod[index], 0)
          );
        return row;
      }),
    [data, shown, rest, ctx]
  );
  const keys = Object.keys(config);
  const scale = useMemo(
    () =>
      niceScale(
        data.periods.map((_, index) =>
          hoursOf(data.users.reduce((sum, u) => sum + u.byPeriod[index], 0))
        )
      ),
    [data]
  );
  return (
    <ChartContainer
      config={config}
      className={className}
      role="img"
      aria-label={t("overTime")}
    >
      <BarChart data={rows} margin={{ left: 4, right: 12, top: 8 }}>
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
        <ChartLegend content={<SeriesLegendContent config={config} />} />
        {keys.map((key) => (
          <Bar
            key={key}
            dataKey={key}
            stackId="hours"
            fill={`var(--color-${key})`}
            isAnimationActive={false}
          />
        ))}
      </BarChart>
    </ChartContainer>
  );
}
