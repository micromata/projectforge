"use client";

import { useTranslations } from "next-intl";
import { KpiTile } from "@/components/shared/kpi-tile";
import {
  HOURS_PER_PERSON_DAY,
  formatHours,
  formatShare,
  hoursOf,
} from "@/components/shared/hours-dashboard/hours-format";
import { useFormatContext } from "@/hooks/use-format";
import { formatCurrency, formatDate, formatNumber } from "@/lib/format";
import type { OrderDashboardData } from "@/lib/rs/order-dashboard";
import { invoicingGap } from "./performance-series";

/**
 * The key figures of the order's statistics: its value, what is invoiced and open, the performance status against
 * the invoices, the hours against the ordered person days, the period elapsed and when the budget runs out.
 */
export function OrderDashboardKpis({ data }: { data: OrderDashboardData }) {
  const t = useTranslations();
  const ctx = useFormatContext();
  const value = data.commissionedNetSum;
  const gap = invoicingGap(data);
  const booked = data.hours.totalMillis;
  const budget = data.budgetMillis;
  const personDays = (millis: number) =>
    `${formatNumber(hoursOf(millis) / HOURS_PER_PERSON_DAY, ctx, 2)} ${t("projectmanagement.personDays.short")}`;
  return (
    <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-6">
      <KpiTile label={t("fibu.auftrag.dashboard.orderValue")}>
        {formatCurrency(value, ctx)}
      </KpiTile>
      <KpiTile
        label={t("fibu.title.fakturiert")}
        note={t("fibu.auftrag.dashboard.invoicingRate", {
          arg0: formatShare(data.invoicedSum, value, ctx) || "–",
        })}
      >
        {formatCurrency(data.invoicedSum, ctx)}
      </KpiTile>
      <KpiTile label={t("fibu.auftrag.dashboard.notYetInvoiced")}>
        {formatCurrency(data.notYetInvoicedSum, ctx)}
      </KpiTile>
      <KpiTile
        label={t("fibu.auftrag.dashboard.performedSum")}
        note={
          gap >= 0
            ? t("fibu.auftrag.dashboard.underInvoiced", {
                arg0: formatCurrency(gap, ctx, 0),
              })
            : t("fibu.auftrag.dashboard.overInvoiced", {
                arg0: formatCurrency(-gap, ctx, 0),
              })
        }
        noteRight={
          value > 0 && data.measurableNetSum < value
            ? t("fibu.auftrag.dashboard.measurableShare", {
                arg0: formatShare(data.measurableNetSum, value, ctx),
              })
            : undefined
        }
        className={gap < 0 ? "text-destructive" : undefined}
      >
        {formatShare(data.performedSum, value, ctx) || "–"}
      </KpiTile>
      <KpiTile
        label={t("hoursDashboard.booked")}
        note={
          budget
            ? `${personDays(booked)} / ${personDays(budget)}`
            : personDays(booked)
        }
        noteRight={budget ? formatShare(booked, budget, ctx) : undefined}
        className={budget && booked > budget ? "text-destructive" : undefined}
      >
        {formatHours(booked, ctx, 1)}
      </KpiTile>
      <KpiTile
        label={t("fibu.auftrag.dashboard.elapsed")}
        note={
          data.periodOfPerformanceBegin && data.periodOfPerformanceEnd
            ? `${formatDate(data.periodOfPerformanceBegin, ctx)} – ${formatDate(data.periodOfPerformanceEnd, ctx)}`
            : undefined
        }
        noteRight={
          data.forecastDay
            ? `${t("hoursDashboard.forecast")}: ${formatDate(data.forecastDay, ctx)}`
            : undefined
        }
      >
        {data.elapsedPercent != null ? `${data.elapsedPercent} %` : "–"}
      </KpiTile>
    </div>
  );
}
