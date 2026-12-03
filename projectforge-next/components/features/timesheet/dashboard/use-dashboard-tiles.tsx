"use client";

import { useTranslations } from "next-intl";
import type { DashboardTile } from "@/components/shared/dashboard/chart-dashboard";
import { useFormatContext } from "@/hooks/use-format";
import { formatYearMonthShort } from "@/lib/format";
import type { TimesheetDashboardData } from "@/lib/rs/timesheet";
import { BurnUpChart } from "./burn-up-chart";
import { HoursMatrix } from "./hours-matrix";
import { PeriodChart } from "./period-chart";
import { RankedBars } from "./ranked-bars";
import type { ApplyFilter } from "./types";
import { useGroupBars } from "./use-group-bars";

/**
 * The tiles of the statistics view. A click on a person or a sub task narrows the list's filter to it, so the
 * view drills down (the filter pills show it, and clearing the pill goes back).
 */
export function useDashboardTiles(
  data: TimesheetDashboardData,
  applyFilter: ApplyFilter
): DashboardTile[] {
  const t = useTranslations("timesheet.dashboard");
  const ctx = useFormatContext();
  const { groupBar, groupLabel } = useGroupBars(applyFilter);
  // The titles of the sub-task tiles by what the backend grouped by (keys spelled out for the i18n scan).
  const titles = {
    SUB_TASKS: { bars: t("bySubTask"), matrix: t("userBySubTask") },
    PROJECTS: { bars: t("byProject"), matrix: t("userByProject") },
    TASKS: { bars: t("byTask"), matrix: t("userByTask") },
  }[data.subTaskGrouping];
  const budget = data.budget;
  // Only where the sheets differ in it at all.
  const distributions = (
    [
      ["costTypes", t("costTypes"), data.costTypes],
      ["tags", t("tags"), data.tags],
      ["locations", t("locations"), data.locations],
    ] as const
  ).filter(([, , groups]) => groups.length > 1);

  const tiles: DashboardTile[] = [
    {
      id: "users",
      title: t("byUser"),
      defaultWidth: "half",
      defaultHeight: "S",
      render: (className) => (
        <RankedBars
          className={className}
          total={data.totalMillis}
          clickHint={t("clickHint")}
          bars={data.users.map((user) => ({
            key: String(user.id),
            label: user.name,
            millis: user.millis,
            onClick: () =>
              applyFilter("user", { id: user.id, displayName: user.name }),
          }))}
        />
      ),
    },
    {
      id: "subTasks",
      title: titles.bars,
      defaultWidth: "half",
      defaultHeight: "S",
      render: (className) => (
        <RankedBars
          className={className}
          total={data.totalMillis}
          clickHint={t("clickHint")}
          bars={data.subTasks.map(groupBar)}
        />
      ),
    },
    {
      id: "overTime",
      title: t("overTime"),
      defaultWidth: budget?.budgetMillis ? "half" : "full",
      render: (className) => <PeriodChart data={data} className={className} />,
    },
  ];
  if (budget?.budgetMillis) {
    tiles.push({
      id: "burnUp",
      title: t("burnUp"),
      defaultWidth: "half",
      render: (className) =>
        budget.complete ? (
          <BurnUpChart
            data={data}
            budgetMillis={budget.budgetMillis!}
            className={className}
          />
        ) : (
          <p className="p-2 text-sm text-muted-foreground">
            {t("burnUpIncomplete")}
          </p>
        ),
    });
  }
  tiles.push(
    {
      id: "userByMonth",
      title: t("userByMonth"),
      defaultWidth: "full",
      // As high as its rows (up to a limit, then it scrolls), not a chart height.
      fixedHeight: true,
      render: () => (
        <HoursMatrix
          className="max-h-[36rem]"
          columns={data.months.map((m) => formatYearMonthShort(m.start, ctx))}
          rows={data.users.map((user) => ({
            id: user.id,
            name: user.name,
            values: user.byMonth,
            total: user.millis,
          }))}
        />
      ),
    },
    {
      id: "userBySubTask",
      title: titles.matrix,
      defaultWidth: "full",
      // As high as its rows (up to a limit, then it scrolls), not a chart height.
      fixedHeight: true,
      render: () => (
        <HoursMatrix
          className="max-h-[36rem]"
          columns={data.subTasks.map(groupLabel)}
          rows={data.users.map((user) => ({
            id: user.id,
            name: user.name,
            values: user.bySubTask,
            total: user.millis,
          }))}
        />
      ),
    }
  );
  distributions.forEach(([id, title, groups]) => {
    tiles.push({
      id,
      title,
      defaultWidth: "third",
      defaultHeight: "S",
      render: (className) => (
        <RankedBars
          className={className}
          total={data.totalMillis}
          bars={groups.map(groupBar)}
        />
      ),
    });
  });
  return tiles;
}
