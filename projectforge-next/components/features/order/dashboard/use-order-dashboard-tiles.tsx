"use client";

import { useMemo } from "react";
import { useTranslations } from "next-intl";
import type { DashboardTile } from "@/components/shared/dashboard/chart-dashboard";
import { BurnUpChart } from "@/components/shared/hours-dashboard/burn-up-chart";
import { formatPeriod } from "@/components/shared/hours-dashboard/hours-format";
import { HoursMatrix } from "@/components/shared/hours-dashboard/hours-matrix";
import { PeriodChart } from "@/components/shared/hours-dashboard/period-chart";
import { RankedBars } from "@/components/shared/hours-dashboard/ranked-bars";
import { useFormatContext } from "@/hooks/use-format";
import { formatYearMonthShort } from "@/lib/format";
import type { OrderDashboardData } from "@/lib/rs/order-dashboard";
import { InvoicingMonthChart } from "./invoicing-month-chart";
import { PerformanceChart } from "./performance-chart";
import { PositionTable } from "./position-table";

/** The tiles of the order's statistics, see OrderDashboardPanel. */
export function useOrderDashboardTiles(
  data: OrderDashboardData
): DashboardTile[] {
  const t = useTranslations();
  const ctx = useFormatContext();
  const hours = data.hours;
  const labels = useMemo(
    () => hours.periods.map((p) => formatPeriod(p, hours.granularity, ctx)),
    [hours, ctx]
  );
  const groupLabel = (name: string, others?: boolean) =>
    others ? t("hoursDashboard.others") : name;
  const budget = data.budgetMillis;
  return [
    {
      id: "burnUp",
      title: t("hoursDashboard.burnUp"),
      defaultWidth: "half",
      // Only from all sheets of the positions: the curve of a part of them says nothing about the budget.
      render: (className) =>
        budget && data.hoursComplete ? (
          <BurnUpChart
            labels={labels}
            cumulativeMillis={data.cumulativeMillis}
            budgetMillis={budget}
            idealMillis={data.idealMillis}
            className={className}
          />
        ) : (
          <p className="p-2 text-sm text-muted-foreground">
            {budget
              ? t("fibu.auftrag.dashboard.hoursIncomplete")
              : t("fibu.auftrag.dashboard.noBudget")}
          </p>
        ),
    },
    {
      id: "performance",
      title: t("fibu.auftrag.dashboard.performance"),
      defaultWidth: "half",
      render: (className) => (
        <PerformanceChart data={data} labels={labels} className={className} />
      ),
    },
    {
      id: "positions",
      title: t("fibu.auftrag.positions"),
      defaultWidth: "full",
      fixedHeight: true,
      render: () => (
        <PositionTable className="max-h-[36rem]" positions={data.positions} />
      ),
    },
    {
      id: "invoicingByMonth",
      title: t("fibu.auftrag.dashboard.invoicingByMonth"),
      defaultWidth: "half",
      render: (className) => (
        <InvoicingMonthChart data={data} className={className} />
      ),
    },
    {
      id: "overTime",
      title: t("hoursDashboard.overTime"),
      defaultWidth: "half",
      render: (className) => <PeriodChart data={hours} className={className} />,
    },
    {
      id: "byPosition",
      title: t("fibu.auftrag.dashboard.byPosition"),
      defaultWidth: "half",
      defaultHeight: "S",
      render: (className) => (
        <RankedBars
          className={className}
          total={hours.totalMillis}
          bars={hours.subTasks.map((group, index) => ({
            key: `${group.id ?? ""}:${index}`,
            label: groupLabel(group.name, group.others),
            millis: group.millis,
            muted: group.others,
          }))}
        />
      ),
    },
    {
      id: "users",
      title: t("hoursDashboard.byUser"),
      defaultWidth: "half",
      defaultHeight: "S",
      render: (className) => (
        <RankedBars
          className={className}
          total={hours.totalMillis}
          bars={hours.users.map((user) => ({
            key: String(user.id),
            label: user.name,
            millis: user.millis,
          }))}
        />
      ),
    },
    {
      id: "userByMonth",
      title: t("hoursDashboard.userByMonth"),
      defaultWidth: "full",
      fixedHeight: true,
      render: () => (
        <HoursMatrix
          className="max-h-[36rem]"
          columns={hours.months.map((m) => formatYearMonthShort(m.start, ctx))}
          rows={hours.users.map((user) => ({
            id: user.id,
            name: user.name,
            values: user.byMonth,
            total: user.millis,
          }))}
        />
      ),
    },
    {
      id: "userByPosition",
      title: t("fibu.auftrag.dashboard.userByPosition"),
      defaultWidth: "full",
      fixedHeight: true,
      render: () => (
        <HoursMatrix
          className="max-h-[36rem]"
          columns={hours.subTasks.map((g) => groupLabel(g.name, g.others))}
          rows={hours.users.map((user) => ({
            id: user.id,
            name: user.name,
            values: user.bySubTask,
            total: user.millis,
          }))}
        />
      ),
    },
  ];
}
