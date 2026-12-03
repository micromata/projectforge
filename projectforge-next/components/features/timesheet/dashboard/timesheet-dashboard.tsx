"use client";

import { useMemo } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { ChartDashboard } from "@/components/shared/dashboard/chart-dashboard";
import { ListNotice } from "@/components/shared/list/list-notice";
import { Spinner } from "@/components/shared/spinner";
import {
  fetchTimesheetDashboard,
  type TimesheetDashboardData,
} from "@/lib/rs/timesheet";
import { DashboardKpis } from "./dashboard-kpis";
import type { ApplyFilter, DashboardViewProps } from "./types";
import { useDashboardTiles } from "./use-dashboard-tiles";

/**
 * The statistics view of the time sheet list (`?tab=statistics`, see TIMESHEET_PAGE.alternativeView): the sheets the
 * list shows for its filter, aggregated by the backend (`TimesheetEntityRest.dashboard`) into key figures and tiles
 * the user can arrange. It sits below the list's toolbar, so it follows the filter edited there — a transient jump
 * (`?taskId=…`) included.
 */
export function TimesheetDashboard({
  filter,
  applyFilter,
}: DashboardViewProps) {
  const t = useTranslations("timesheet.dashboard");
  // The filter as the list sends it drives the key; under ["timesheet"], so a write that refreshes the list
  // refreshes this too.
  const key = useMemo(() => JSON.stringify(filter), [filter]);
  const query = useQuery({
    queryKey: ["timesheet", "dashboard", key],
    queryFn: ({ signal }) => fetchTimesheetDashboard(filter, signal),
    placeholderData: keepPreviousData,
  });
  if (query.isError) {
    return (
      <p className="p-4 text-sm text-destructive">
        {query.error instanceof Error
          ? query.error.message
          : String(query.error)}
      </p>
    );
  }
  if (query.isPending) {
    return (
      <div className="flex flex-1 items-center justify-center p-8">
        <Spinner />
      </div>
    );
  }
  if (query.data.count === 0) {
    return <p className="p-4 text-sm text-muted-foreground">{t("empty")}</p>;
  }
  return <DashboardContent data={query.data} applyFilter={applyFilter} />;
}

function DashboardContent({
  data,
  applyFilter,
}: {
  data: TimesheetDashboardData;
  applyFilter: ApplyFilter;
}) {
  const t = useTranslations("timesheet.dashboard");
  const tiles = useDashboardTiles(data, applyFilter);
  return (
    <div className="space-y-4 p-4">
      {data.truncated && (
        <ListNotice tone="warning">{t("truncated")}</ListNotice>
      )}
      <DashboardKpis data={data} />
      <ChartDashboard id="timesheet.statistics" tiles={tiles} />
    </div>
  );
}
