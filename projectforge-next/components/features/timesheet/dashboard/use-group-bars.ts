"use client";

import { useTranslations } from "next-intl";
import type { TimesheetDashboardGroup } from "@/lib/rs/timesheet";
import type { RankedBar } from "@/components/shared/hours-dashboard/ranked-bars";
import type { ApplyFilter } from "./types";

/**
 * How a group of the statistics (a sub task, project, cost type, tag, location) reads: "others" and "none" muted, the
 * sheets booked directly on the filtered task marked as such. A task group narrows the list's filter to that task on
 * click — not the "direct" one, which is the filtered task itself.
 */
export function useGroupBars(applyFilter: ApplyFilter) {
  const t = useTranslations("timesheet.dashboard");
  const h = useTranslations("hoursDashboard");
  const groupLabel = (group: TimesheetDashboardGroup): string =>
    group.others ? h("others") : group.name || t("none");
  const groupBar = (
    group: TimesheetDashboardGroup,
    index: number
  ): RankedBar => {
    const taskId = group.taskId;
    return {
      key: `${group.id ?? ""}:${group.name}:${index}`,
      label: group.direct ? `${group.name} ${t("direct")}` : groupLabel(group),
      millis: group.millis,
      muted: group.others || group.name === "",
      onClick:
        taskId != null && !group.direct
          ? () => applyFilter("task", { id: taskId, displayName: group.name })
          : undefined,
    };
  };
  return { groupBar, groupLabel };
}
