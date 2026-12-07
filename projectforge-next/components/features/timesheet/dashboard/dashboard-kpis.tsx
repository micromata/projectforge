"use client";

import { useTranslations } from "next-intl";
import { KpiTile } from "@/components/shared/kpi-tile";
import { useFormatContext } from "@/hooks/use-format";
import { formatDate, formatNumber } from "@/lib/format";
import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import {
  HOURS_PER_PERSON_DAY,
  formatHours,
  hoursOf,
} from "@/components/shared/hours-dashboard/hours-format";

/**
 * The key figures above the charts: the booked hours (and person days), the number of sheets and persons, the
 * period with the average per person-day, and — with a task filtered — its budget and when it runs out.
 */
export function DashboardKpis({ data }: { data: TimesheetDashboardData }) {
  const t = useTranslations("timesheet.dashboard");
  const h = useTranslations("hoursDashboard");
  const root = useTranslations();
  const ctx = useFormatContext();
  const personDays = hoursOf(data.totalMillis) / HOURS_PER_PERSON_DAY;
  const consumption = data.budget?.consumption;
  const forecastDay = data.budget?.forecastDay;
  return (
    <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-5">
      <KpiTile
        label={h("booked")}
        note={`${formatNumber(personDays, ctx, 2)} ${root("projectmanagement.personDays.short")}`}
      >
        {formatHours(data.totalMillis, ctx, 2)}
      </KpiTile>
      <KpiTile
        label={t("timesheets")}
        note={t("persons", { arg0: formatNumber(data.userCount, ctx, 0) })}
      >
        {formatNumber(data.count, ctx, 0)}
      </KpiTile>
      <KpiTile
        label={t("period")}
        note={t("avgPerPersonDay", {
          arg0: formatHours(data.avgMillisPerPersonDay, ctx, 1),
        })}
      >
        {data.firstDay && data.lastDay
          ? `${formatDate(data.firstDay, ctx)} – ${formatDate(data.lastDay, ctx)}`
          : "–"}
      </KpiTile>
      {consumption && (
        <KpiTile
          label={h("budget")}
          note={
            consumption.budget
              ? `${consumption.booked} / ${consumption.budget}`
              : (consumption.booked ?? undefined)
          }
          noteRight={
            !consumption.remaining
              ? undefined
              : consumption.overbooked
                ? t("overbooked", { arg0: consumption.remaining })
                : t("remaining", { arg0: consumption.remaining })
          }
          className={consumption.overbooked ? "text-destructive" : undefined}
        >
          {consumption.budget ? `${consumption.percentage ?? 0} %` : "–"}
        </KpiTile>
      )}
      {forecastDay && (
        <KpiTile label={h("forecast")} note={h("forecastNote")}>
          {formatDate(forecastDay, ctx)}
        </KpiTile>
      )}
    </div>
  );
}
